package com.k2so.watcher.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

/**
 * Nightly full scan, plus a quick scan every 15 minutes that keeps online state and
 * device alerts close to real time. Both are the same discovery (one nmap -sn per VLAN
 * plus the router ARP table); quick scans are kept for a day only.
 */
@Service
public class ScheduledScanService {

    private static final Logger logger = LoggerFactory.getLogger(ScheduledScanService.class);

    private final NetworkScannerService networkScannerService;
    private final ScanHistoryService scanHistoryService;
    private final boolean schedulerEnabled;
    private final Sleeper sleeper;

    /** Pause between checks while the nightly scan waits for a running scan. */
    @FunctionalInterface
    interface Sleeper {
        void sleep(long millis) throws InterruptedException;
    }

    static final long WAIT_STEP_MS = 30_000;
    static final int WAIT_STEPS = 60; // up to 30 minutes

    @Autowired
    public ScheduledScanService(NetworkScannerService networkScannerService, ScanHistoryService scanHistoryService,
                                @Value("${k2so.scheduler.enabled:true}") boolean schedulerEnabled) {
        this(networkScannerService, scanHistoryService, schedulerEnabled, Thread::sleep);
    }

    ScheduledScanService(NetworkScannerService networkScannerService, ScanHistoryService scanHistoryService,
                         boolean schedulerEnabled, Sleeper sleeper) {
        this.networkScannerService = networkScannerService;
        this.scanHistoryService = scanHistoryService;
        this.schedulerEnabled = schedulerEnabled;
        this.sleeper = sleeper;
    }

    /** The nightly scan is the one kept long-term: it waits for a quick scan to finish rather than skip. */
    @Scheduled(cron = "${k2so.scheduler.cron:0 0 2 * * *}")
    public void performScheduledScan() {
        if (!schedulerEnabled) {
            return;
        }
        try {
            for (int i = 0; i < WAIT_STEPS && networkScannerService.isScanInProgress(); i++) {
                sleeper.sleep(WAIT_STEP_MS);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return;
        }
        run("SCHEDULED");
    }

    /** At 5, 20, 35 and 50 past the hour by default: never on the nightly scan's minute. */
    @Scheduled(cron = "${k2so.scheduler.quick-cron:0 5/15 * * * *}")
    public void performQuickScan() {
        if (run(ScanHistoryService.QUICK)) {
            try {
                scanHistoryService.pruneQuickScans();
            } catch (RuntimeException e) {
                logger.warn("Could not prune old quick scans: {}", e.getMessage());
            }
        }
    }

    private boolean run(String type) {
        if (!schedulerEnabled) {
            logger.debug("Scheduled scanning is disabled");
            return false;
        }
        if (networkScannerService.isScanInProgress()) {
            logger.info("Skipping {} scan: another scan is in progress", type);
            return false;
        }
        logger.info("Starting {} network scan", type);
        try {
            networkScannerService.startScan(type);
            return true;
        } catch (Exception e) {
            logger.error("Error during {} scan", type, e);
            return false;
        }
    }
}
