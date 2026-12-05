package com.k2so.watcher.service;

import com.k2so.watcher.dto.DiscoveredHost;
import com.k2so.watcher.model.Device;
import com.k2so.watcher.model.DeviceServiceUrl;
import com.k2so.watcher.model.DeviceType;
import com.k2so.watcher.repository.DeviceRepository;
import com.k2so.watcher.repository.ScanResultRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.autoconfigure.orm.jpa.TestEntityManager;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@DataJpaTest
class DiscoveredHostReconcilerTest {

    @Autowired
    private DeviceRepository devices;
    @Autowired
    private ScanResultRepository scanResults;
    @Autowired
    private TestEntityManager em;

    private DiscoveredHostReconciler reconciler;

    @BeforeEach
    void setUp() {
        MacVendorService vendors = mock(MacVendorService.class);
        when(vendors.lookupVendor(anyString())).thenReturn("Acme");
        DeviceIdentificationService identify = mock(DeviceIdentificationService.class);
        when(identify.identifyDeviceType(any())).thenReturn(DeviceType.UNKNOWN);
        reconciler = new DiscoveredHostReconciler(devices, scanResults, vendors, identify);
    }

    private Device device(String mac, String ip) {
        Device d = new Device();
        d.setMacAddress(mac);
        d.setIpAddress(ip);
        return em.persistAndFlush(d);
    }

    private void flush() {
        em.flush();
        em.clear();
    }

    @Test
    void routedHostGetsItsMacFromTheRouterArpTable() {
        DiscoveredHostReconciler.Result result = reconciler.reconcile(
                List.of(new DiscoveredHost("10.40.30.47", null, null, null)),
                Map.of("10.40.30.47", "10:2C:6B:3C:C6:5C"));
        flush();

        assertEquals(1, result.entries().size());
        assertTrue(result.entries().get(0).isNew());
        Device saved = devices.findByMacAddress("10:2C:6B:3C:C6:5C").orElseThrow();
        assertEquals("10.40.30.47", saved.getIpAddress());
        assertTrue(saved.isOnline());
        assertEquals("Acme", saved.getVendor());
    }

    @Test
    void hostWithoutAnyMacIsSkippedNotInvented() {
        DiscoveredHostReconciler.Result result = reconciler.reconcile(
                List.of(new DiscoveredHost("10.40.30.55", "", null, null)), Map.of());
        flush();

        assertEquals(0, devices.count());
        assertEquals(List.of("10.40.30.55"), result.skippedWithoutMac());
    }

    @Test
    void duplicateIpsInTheDatabaseNoLongerBreakTheScan() {
        device("AA:AA:AA:AA:AA:01", "10.40.30.143");
        device("AA:AA:AA:AA:AA:02", "10.40.30.143");

        reconciler.reconcile(List.of(new DiscoveredHost("10.40.30.143", "20:DF:B9:27:A0:17", "ghm", null)), Map.of());
        flush();

        assertEquals(List.of("20:DF:B9:27:A0:17"), devices.findAllByIpAddress("10.40.30.143").stream()
                .map(Device::getMacAddress).toList());
        assertNull(devices.findByMacAddress("AA:AA:AA:AA:AA:01").orElseThrow().getIpAddress());
    }

    @Test
    void knownDeviceKeepsIdentityWhenItsIpChanges() {
        Device phone = device("5E:BA:A8:AA:8F:4B", "10.40.30.54");
        phone.setCustomName("Phone");
        flush();

        DiscoveredHostReconciler.Result result = reconciler.reconcile(
                List.of(new DiscoveredHost("10.40.30.60", "5e-ba-a8-aa-8f-4b", null, null)), Map.of());
        flush();

        assertFalse(result.entries().get(0).isNew());
        Device saved = devices.findByMacAddress("5E:BA:A8:AA:8F:4B").orElseThrow();
        assertEquals("10.40.30.60", saved.getIpAddress());
        assertEquals("Phone", saved.getCustomName());
        assertEquals(1, devices.count());
    }

    @Test
    void namedPlaceholderAtSameIpIsMergedIntoTheRealDevice() {
        Device placeholder = device("fe:00:48:23:b8:4d", "10.40.30.10");
        placeholder.setCustomName("Mosquito Bridge");
        placeholder.setTrusted(true);
        placeholder.setKnown(true);
        placeholder.setNotes("MQTT bridge");
        placeholder.addServiceUrl(new DeviceServiceUrl(placeholder, "MQTT UI", ":8080"));
        em.persistAndFlush(placeholder);
        flush();

        reconciler.reconcile(List.of(new DiscoveredHost("10.40.30.10", null, null, null)),
                Map.of("10.40.30.10", "DC:A6:32:8E:00:12"));
        flush();

        assertEquals(1, devices.count());
        Device real = devices.findByMacAddress("DC:A6:32:8E:00:12").orElseThrow();
        assertEquals("Mosquito Bridge", real.getCustomName());
        assertTrue(real.isTrusted());
        assertTrue(real.isKnown());
        assertEquals("MQTT bridge", real.getNotes());
        assertEquals(1, real.getServiceUrls().size());
    }

    @Test
    void devicesNotSeenAreMarkedOfflineAndSeenOnesOnline() {
        Device gone = device("AA:AA:AA:AA:AA:09", "10.40.30.9");
        gone.setOnline(true);
        flush();

        reconciler.reconcile(List.of(new DiscoveredHost("10.40.30.3", "68:4A:76:90:16:6D", null, "eero")), Map.of());
        flush();

        assertFalse(devices.findByMacAddress("AA:AA:AA:AA:AA:09").orElseThrow().isOnline());
        Device eero = devices.findByMacAddress("68:4A:76:90:16:6D").orElseThrow();
        assertTrue(eero.isOnline());
        assertEquals("eero", eero.getVendor());
    }

    @Test
    void sameHostReportedTwiceIsProcessedOnce() {
        DiscoveredHostReconciler.Result result = reconciler.reconcile(List.of(
                new DiscoveredHost("10.40.30.3", "68:4A:76:90:16:6D", null, null),
                new DiscoveredHost("10.40.30.3", "68:4A:76:90:16:6D", null, null)), Map.of());

        assertEquals(1, result.entries().size());
    }
}
