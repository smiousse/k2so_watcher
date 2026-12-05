package com.k2so.watcher.service;

import com.k2so.watcher.model.NetworkScan;
import com.k2so.watcher.repository.NetworkScanRepository;
import com.k2so.watcher.repository.ScanResultRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;

/**
 * Scan history. Quick scans (every 15 minutes) only keep devices' online state fresh:
 * they are kept for {@link #QUICK_RETENTION} and left out of the scan list.
 */
@Service
public class ScanHistoryService {

    public static final String QUICK = "QUICK";
    static final Duration QUICK_RETENTION = Duration.ofHours(24);
    private static final Logger log = LoggerFactory.getLogger(ScanHistoryService.class);

    private final NetworkScanRepository scans;
    private final ScanResultRepository results;

    public ScanHistoryService(NetworkScanRepository scans, ScanResultRepository results) {
        this.scans = scans;
        this.results = results;
    }

    @Transactional
    public int pruneQuickScans() {
        return pruneQuickScans(LocalDateTime.now());
    }

    @Transactional
    public int pruneQuickScans(LocalDateTime now) {
        List<Long> old = scans.findIdsByScanTypeAndStartedAtBefore(QUICK, now.minus(QUICK_RETENTION));
        if (old.isEmpty()) {
            return 0;
        }
        results.deleteByNetworkScanIdIn(old);
        scans.deleteAllByIdInBatch(old);
        log.debug("Removed {} quick scans older than {}", old.size(), QUICK_RETENTION);
        return old.size();
    }

    /** Latest manual and nightly scans, newest first. */
    @Transactional(readOnly = true)
    public List<NetworkScan> recentFullScans(int limit) {
        return scans.findByScanTypeNotOrderByStartedAtDesc(QUICK, PageRequest.of(0, limit));
    }
}
