package com.k2so.watcher.service;

import com.k2so.watcher.model.Device;
import com.k2so.watcher.repository.DeviceRepository;
import com.k2so.watcher.repository.ScanResultRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.autoconfigure.orm.jpa.TestEntityManager;

import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.*;

@DataJpaTest
class StalePrivateMacCleanupTest {

    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 20, 3, 30);

    @Autowired
    private DeviceRepository devices;
    @Autowired
    private ScanResultRepository scanResults;
    @Autowired
    private TestEntityManager em;

    private Device device(String mac, boolean known, boolean online, LocalDateTime lastSeen, String name) {
        Device d = new Device();
        d.setMacAddress(mac);
        d.setKnown(known);
        d.setOnline(online);
        d.setCustomName(name);
        d = em.persistAndFlush(d);
        d.setLastSeen(lastSeen);
        return em.persistAndFlush(d);
    }

    @Test
    void forgottenUnknownPrivateMacsAreDeleted() {
        device("7A:CC:31:4E:9C:04", false, false, NOW.minusDays(15), null);   // old rotated MAC: deleted
        device("2A:7F:55:56:D6:40", false, false, NOW.minusDays(3), null);    // recent: kept
        device("62:1F:4A:D8:B8:C8", true, false, NOW.minusDays(40), "iPad");  // known: kept
        device("C6:1E:C1:CD:D0:C0", false, false, NOW.minusDays(40), "Guest"); // named by hand: kept
        device("24:4C:AB:56:80:7E", false, false, NOW.minusDays(40), null);   // real hardware MAC: kept
        device("B2:42:EC:81:AF:21", false, true, NOW.minusDays(40), null);    // online now: kept
        Device parent = device("62:7C:0E:D4:25:C6", false, false, NOW.minusDays(20), null);
        Device child = device("00:11:22:33:44:55", true, true, NOW, "VM");
        child.setParentId(parent.getId());
        em.persistAndFlush(child);
        em.clear();

        int removed = new StalePrivateMacCleanup(devices, scanResults).cleanup(NOW);
        em.flush();
        em.clear();

        assertEquals(1, removed);
        assertTrue(devices.findByMacAddress("7A:CC:31:4E:9C:04").isEmpty());
        assertTrue(devices.findByMacAddress("62:7C:0E:D4:25:C6").isPresent(), "another device is parented under it");
        assertEquals(parent.getId(), devices.findByMacAddress("00:11:22:33:44:55").orElseThrow().getParentId());
    }

    @Test
    void handSetLinkTypeCountsAsUserData() {
        Device d = device("7A:CC:31:4E:9C:05", false, false, NOW.minusDays(30), null);
        d.setLinkType(com.k2so.watcher.model.LinkType.WIRED);
        em.persistAndFlush(d);
        em.clear();

        assertEquals(0, new StalePrivateMacCleanup(devices, scanResults).cleanup(NOW));
    }
}
