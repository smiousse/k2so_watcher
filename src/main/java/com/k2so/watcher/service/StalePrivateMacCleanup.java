package com.k2so.watcher.service;

import com.k2so.watcher.model.Device;
import com.k2so.watcher.repository.DeviceRepository;
import com.k2so.watcher.repository.ScanResultRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;

/**
 * Deletes unknown devices with a private (randomized) MAC that have been offline for
 * {@link #RETENTION}: a rotated-away address never comes back, so these records only
 * pile up. Anything known, named, pinned or otherwise edited by hand is kept, and so are
 * devices with a real (vendor) MAC and devices other devices are parented under.
 */
@Service
public class StalePrivateMacCleanup {

    static final Duration RETENTION = Duration.ofDays(14);
    private static final Logger log = LoggerFactory.getLogger(StalePrivateMacCleanup.class);

    private final DeviceRepository devices;
    private final ScanResultRepository scanResults;

    public StalePrivateMacCleanup(DeviceRepository devices, ScanResultRepository scanResults) {
        this.devices = devices;
        this.scanResults = scanResults;
    }

    @Scheduled(cron = "${k2so.cleanup.private-mac-cron:0 30 3 * * *}")
    @Transactional
    public void scheduledCleanup() {
        cleanup(LocalDateTime.now());
    }

    @Transactional
    public int cleanup(LocalDateTime now) {
        LocalDateTime cutoff = now.minus(RETENTION);
        List<Device> stale = devices.findByKnownFalse().stream()
                .filter(d -> MacVendorService.isRandomized(d.getMacAddress()))
                .filter(d -> !d.isOnline() && d.getLastSeen() != null && d.getLastSeen().isBefore(cutoff))
                .filter(d -> !PlaceholderDeviceCleanup.hasUserData(d))
                .filter(d -> devices.findByParentId(d.getId()).isEmpty()) // others hang off it: keep
                .toList();
        for (Device d : stale) {
            // keep a trace of what was removed: the record itself is gone after this
            log.info("Removing unknown private-MAC device {} (last IP {}, first seen {}, last seen {})",
                    d.getMacAddress(), d.getIpAddress(), d.getFirstSeen(), d.getLastSeen());
            scanResults.deleteByDeviceId(d.getId());
            devices.delete(d);
        }
        if (!stale.isEmpty()) {
            log.info("Removed {} unknown private-MAC devices offline for more than {} days", stale.size(), RETENTION.toDays());
        }
        return stale.size();
    }
}
