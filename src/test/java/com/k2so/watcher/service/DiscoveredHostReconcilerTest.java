package com.k2so.watcher.service;

import com.k2so.watcher.dto.DiscoveredHost;
import com.k2so.watcher.model.Device;
import com.k2so.watcher.model.DeviceType;
import com.k2so.watcher.repository.DeviceRepository;
import com.k2so.watcher.repository.ScanResultRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.autoconfigure.orm.jpa.TestEntityManager;

import java.util.HashMap;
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
    void namedPlaceholderIsNeverMergedIntoWhoeverHasItsIpNow() {
        Device placeholder = device("fe:00:48:23:b8:4d", "10.40.30.45");
        placeholder.setCustomName("Kid's iPad");
        placeholder.setTrusted(true);
        placeholder.setKnown(true);
        em.persistAndFlush(placeholder);
        flush();

        reconciler.reconcile(List.of(new DiscoveredHost("10.40.30.45", null, null, null)),
                Map.of("10.40.30.45", "DE:AD:BE:EF:00:01"));
        flush();

        Device newcomer = devices.findByMacAddress("DE:AD:BE:EF:00:01").orElseThrow();
        assertNull(newcomer.getCustomName());
        assertFalse(newcomer.isKnown());
        assertFalse(newcomer.isTrusted());
        Device kept = devices.findByMacAddress("fe:00:48:23:b8:4d").orElseThrow();
        assertEquals("Kid's iPad", kept.getCustomName());
        assertNull(kept.getIpAddress());
    }

    @Test
    void hostAnsweringWithoutMacKeepsTheDeviceAtThatIpOnline() {
        Device phone = device("5E:BA:A8:AA:8F:4B", "10.40.30.54");
        phone.setOnline(true);
        flush();

        reconciler.reconcile(List.of(new DiscoveredHost("10.40.30.54", "", null, null)), Map.of());
        flush();

        assertTrue(devices.findByMacAddress("5E:BA:A8:AA:8F:4B").orElseThrow().isOnline());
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
        assertEquals("Acme", eero.getVendor(), "the vendor list wins over the scanner's string");
    }

    @Test
    void sameHostReportedTwiceIsProcessedOnce() {
        DiscoveredHostReconciler.Result result = reconciler.reconcile(List.of(
                new DiscoveredHost("10.40.30.3", "68:4A:76:90:16:6D", null, null),
                new DiscoveredHost("10.40.30.3", "68:4A:76:90:16:6D", null, null)), Map.of());

        assertEquals(1, result.entries().size());
    }

    @Test
    void entrySaysWhetherTheDeviceJustCameOnline() {
        Device asleep = device("62:1F:4A:D8:B8:C8", "10.40.30.52");
        Device awake = device("A4:0E:2B:18:22:82", "10.40.30.34");
        awake.setOnline(true);
        em.persistAndFlush(awake);
        flush();

        DiscoveredHostReconciler.Result result = reconciler.reconcile(List.of(
                new DiscoveredHost("10.40.30.52", "62:1F:4A:D8:B8:C8", null, null),
                new DiscoveredHost("10.40.30.34", "A4:0E:2B:18:22:82", null, null),
                new DiscoveredHost("10.40.30.60", "AA:BB:CC:00:00:60", null, null)), Map.of());

        Map<String, Boolean> cameOnline = new HashMap<>();
        result.entries().forEach(e -> cameOnline.put(e.device().getMacAddress(), e.cameOnline()));
        assertTrue(cameOnline.get("62:1F:4A:D8:B8:C8"));
        assertFalse(cameOnline.get("A4:0E:2B:18:22:82"));
        assertTrue(cameOnline.get("AA:BB:CC:00:00:60"), "a new device comes online too");
        assertFalse(asleep.isOnline(), "helper persists devices offline");
    }

    @Test
    void currentVendorListBeatsTheScannersOldOne() {
        MacVendorService vendors = mock(MacVendorService.class);
        when(vendors.lookupVendor("64:9D:38:02:48:D3")).thenReturn("Google, Inc.");
        when(vendors.lookupVendor("AA:BB:CC:00:00:61")).thenReturn("Unknown");
        when(vendors.lookupVendor("AA:BB:CC:00:00:62")).thenReturn("Unknown");
        DeviceIdentificationService identify = mock(DeviceIdentificationService.class);
        when(identify.identifyDeviceType(any())).thenReturn(DeviceType.UNKNOWN);
        DiscoveredHostReconciler r = new DiscoveredHostReconciler(devices, scanResults, vendors, identify);

        r.reconcile(List.of(
                new DiscoveredHost("10.40.30.54", "64:9D:38:02:48:D3", null, "Unknown"),
                new DiscoveredHost("10.40.30.61", "AA:BB:CC:00:00:61", null, "Acme Old Name"),
                new DiscoveredHost("10.40.30.62", "AA:BB:CC:00:00:62", null, "(Unknown: locally administered)")), Map.of());

        assertEquals("Google, Inc.", devices.findByMacAddress("64:9D:38:02:48:D3").orElseThrow().getVendor());
        assertEquals("Acme Old Name", devices.findByMacAddress("AA:BB:CC:00:00:61").orElseThrow().getVendor());
        assertEquals("Unknown", devices.findByMacAddress("AA:BB:CC:00:00:62").orElseThrow().getVendor());
    }

    @Test
    void newDeviceListedInTheInventoryArrivesKnown() {
        MacVendorService vendors = mock(MacVendorService.class);
        when(vendors.lookupVendor(anyString())).thenReturn("Private (randomized MAC)");
        DeviceIdentificationService identify = mock(DeviceIdentificationService.class);
        when(identify.identifyDeviceType(any())).thenReturn(DeviceType.UNKNOWN);
        InventoryImportService inventory = mock(InventoryImportService.class);
        when(inventory.applyListed(any())).thenAnswer(inv -> {
            Device d = inv.getArgument(0);
            d.setCustomName("iPad");
            d.setKnown(true);
            return true;
        });
        DiscoveredHostReconciler r = new DiscoveredHostReconciler(devices, scanResults, vendors, identify, inventory);

        DiscoveredHostReconciler.Result result = r.reconcile(
                List.of(new DiscoveredHost("10.40.30.52", "62:1F:4A:D8:B8:C8", null, null)), Map.of());

        assertTrue(result.entries().get(0).isNew());
        Device saved = devices.findByMacAddress("62:1F:4A:D8:B8:C8").orElseThrow();
        assertTrue(saved.isKnown());
        assertEquals("iPad", saved.getCustomName());
    }
}
