package com.k2so.watcher.service;

import com.k2so.watcher.model.Device;
import com.k2so.watcher.model.NetworkScan;
import com.k2so.watcher.model.ScanResult;
import com.k2so.watcher.repository.NetworkScanRepository;
import com.k2so.watcher.repository.ScanResultRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.autoconfigure.orm.jpa.TestEntityManager;

import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

@DataJpaTest
class ScanHistoryServiceTest {

    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 5, 14, 0);

    @Autowired
    private NetworkScanRepository scans;
    @Autowired
    private ScanResultRepository results;
    @Autowired
    private TestEntityManager em;

    private NetworkScan scan(String type, LocalDateTime startedAt) {
        NetworkScan s = new NetworkScan();
        s.setScanType(type);
        s.setStatus("COMPLETED");
        s = em.persistAndFlush(s);
        s.setStartedAt(startedAt);
        s = em.persistAndFlush(s);
        Device d = new Device();
        d.setMacAddress(String.format("AA:00:00:00:%02X:%02X", s.getId() / 256, s.getId() % 256));
        d = em.persistAndFlush(d);
        ScanResult r = new ScanResult();
        r.setNetworkScan(s);
        r.setDevice(d);
        r.setIpAddress("10.40.30.9");
        em.persistAndFlush(r);
        return s;
    }

    @Test
    void deletesQuickScansOlderThanADayWithTheirResults() {
        NetworkScan oldQuick = scan("QUICK", NOW.minusHours(30));
        NetworkScan freshQuick = scan("QUICK", NOW.minusHours(2));
        NetworkScan oldNightly = scan("SCHEDULED", NOW.minusDays(40));
        NetworkScan oldManual = scan("MANUAL", NOW.minusDays(40));
        em.clear();

        int removed = new ScanHistoryService(scans, results).pruneQuickScans(NOW);
        em.flush();
        em.clear();

        assertEquals(1, removed);
        assertFalse(scans.existsById(oldQuick.getId()));
        assertTrue(scans.existsById(freshQuick.getId()));
        assertTrue(scans.existsById(oldNightly.getId()));
        assertTrue(scans.existsById(oldManual.getId()));
        assertTrue(results.findByNetworkScanId(oldQuick.getId()).isEmpty());
        assertEquals(1, results.findByNetworkScanId(freshQuick.getId()).size());
    }

    @Test
    void scanListLeavesQuickScansOut() {
        scan("QUICK", NOW.minusMinutes(5));
        scan("MANUAL", NOW.minusHours(1));
        scan("SCHEDULED", NOW.minusHours(12));
        em.clear();

        List<NetworkScan> listed = new ScanHistoryService(scans, results).recentFullScans(20);

        assertEquals(List.of("MANUAL", "SCHEDULED"), listed.stream().map(NetworkScan::getScanType).toList());
    }
}
