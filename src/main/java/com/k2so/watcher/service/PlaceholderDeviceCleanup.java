package com.k2so.watcher.service;

import com.k2so.watcher.model.Device;
import com.k2so.watcher.repository.DeviceRepository;
import com.k2so.watcher.repository.ScanResultRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Locale;

/**
 * Removes the fake devices older scanner versions created for hosts on a routed VLAN
 * (no MAC visible): MACs like {@code fe:00:xx:xx:xx:xx} or {@code 00:00:} followed by the IP.
 * A new one appeared every time a phone changed IP. Placeholders carrying anything the
 * user entered (name, trusted/known flag, notes, pin, service links) are kept for the
 * user to review and delete; they are never merged automatically.
 * Safe to run on every start; it does nothing once the database is clean.
 */
@Component
public class PlaceholderDeviceCleanup implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(PlaceholderDeviceCleanup.class);

    private final DeviceRepository deviceRepository;
    private final ScanResultRepository scanResultRepository;

    public PlaceholderDeviceCleanup(DeviceRepository deviceRepository, ScanResultRepository scanResultRepository) {
        this.deviceRepository = deviceRepository;
        this.scanResultRepository = scanResultRepository;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        cleanup();
    }

    /** Removes unused placeholders and returns how many were deleted. */
    @Transactional
    public int cleanup() {
        List<Device> junk = deviceRepository.findAll().stream()
                .filter(d -> isPlaceholder(d.getMacAddress(), d.getIpAddress(), d.getVendor()))
                .filter(d -> !hasUserData(d))
                .toList();
        for (Device device : junk) {
            // children fall back to an inferred parent on the map
            deviceRepository.findByParentId(device.getId()).forEach(child -> child.setParentId(null));
            scanResultRepository.deleteByDeviceId(device.getId());
            deviceRepository.delete(device);
        }
        if (!junk.isEmpty()) {
            log.info("Removed {} placeholder devices left by older scans (hosts seen without a MAC)", junk.size());
        }
        return junk.size();
    }

    /**
     * Legacy placeholders: {@code 00:00:} followed by the IP octets, or {@code fe:00:...} on a
     * device the old scanner tagged "Cross-VLAN". The vendor check keeps real randomized
     * MACs that happen to start with FE:00 out of it.
     */
    public static boolean isPlaceholder(String mac, String ip, String vendor) {
        if (mac == null) {
            return false;
        }
        String m = mac.toLowerCase(Locale.ROOT);
        if (ip != null && m.equals("00:00:" + ip.replace('.', ':'))) {
            return true;
        }
        return m.startsWith("fe:00:") && vendor != null && vendor.contains("Cross-VLAN");
    }

    static boolean hasUserData(Device d) {
        return (d.getCustomName() != null && !d.getCustomName().isBlank())
                || d.isTrusted() || d.isKnown() || d.isPinned()
                || d.getParentId() != null || d.getStoredRole() != null || d.getLinkType() != null
                || (d.getNotes() != null && !d.getNotes().isBlank())
                || (d.getServiceUrl() != null && !d.getServiceUrl().isBlank())
                || !d.getServiceUrls().isEmpty();
    }
}
