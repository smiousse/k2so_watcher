package com.k2so.watcher.service;

import com.k2so.watcher.model.Device;
import com.k2so.watcher.model.ScanResult;
import com.k2so.watcher.repository.DeviceRepository;
import com.k2so.watcher.repository.ScanResultRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.autoconfigure.orm.jpa.TestEntityManager;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

@DataJpaTest
class PlaceholderDeviceCleanupTest {

    @Autowired
    private DeviceRepository devices;
    @Autowired
    private ScanResultRepository scanResults;
    @Autowired
    private TestEntityManager em;

    private Device device(String mac, String ip, String name) {
        Device d = new Device();
        d.setMacAddress(mac);
        d.setIpAddress(ip);
        d.setCustomName(name);
        return em.persistAndFlush(d);
    }

    @Test
    void removesUnnamedPlaceholdersAndTheirScanResults() {
        Device junk = device("fe:00:48:23:b8:cf", "10.40.30.56", null);
        ScanResult r = new ScanResult();
        r.setDevice(junk);
        r.setIpAddress("10.40.30.56");
        em.persistAndFlush(r);
        device("00:00:10:40:30:41", "10.40.30.41", null);
        device("30:E3:A4:59:A5:BA", "10.40.30.40", null);
        em.clear();

        int removed = new PlaceholderDeviceCleanup(devices, scanResults).cleanup();
        em.flush();
        em.clear();

        assertEquals(2, removed);
        assertEquals(List.of("30:E3:A4:59:A5:BA"), devices.findAll().stream().map(Device::getMacAddress).toList());
        assertEquals(0, scanResults.count());
    }

    @Test
    void keepsPlaceholdersCarryingUserData() {
        device("fe:00:48:23:b8:4d", "10.40.30.10", "Mosquito Bridge");
        Device trusted = device("fe:00:48:23:b8:51", "10.40.30.14", null);
        trusted.setTrusted(true);
        em.persistAndFlush(trusted);
        em.clear();

        assertEquals(0, new PlaceholderDeviceCleanup(devices, scanResults).cleanup());
        assertEquals(2, devices.count());
    }

    @Test
    void ipEncodedPlaceholderOnlyMatchesItsOwnIp() {
        device("00:00:10:40:30:40", "10.40.30.99", null);
        em.clear();

        assertEquals(0, new PlaceholderDeviceCleanup(devices, scanResults).cleanup());
    }

    @Test
    void isPlaceholderRecognisesBothLegacyForms() {
        assertTrue(PlaceholderDeviceCleanup.isPlaceholder("fe:00:48:23:b8:cf", "10.40.30.56"));
        assertTrue(PlaceholderDeviceCleanup.isPlaceholder("FE:00:4C:A6:50:43", "10.40.30.1"));
        assertTrue(PlaceholderDeviceCleanup.isPlaceholder("00:00:10:40:30:40", "10.40.30.40"));
        assertFalse(PlaceholderDeviceCleanup.isPlaceholder("FE:ED:7C:2B:D0:53", "10.40.30.170"));
        assertFalse(PlaceholderDeviceCleanup.isPlaceholder("0C:96:E6:20:E6:9B", "10.40.30.20"));
    }
}
