package com.k2so.watcher.service;

import com.k2so.watcher.dto.DiscoveredHost;
import com.k2so.watcher.model.Device;
import com.k2so.watcher.model.DeviceServiceUrl;
import com.k2so.watcher.model.DeviceType;
import com.k2so.watcher.repository.DeviceRepository;
import com.k2so.watcher.repository.ScanResultRepository;
import com.k2so.watcher.util.NetworkUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.*;

/**
 * Turns scanner output into device records.
 * <ul>
 *   <li>The MAC address is a device's identity; the IP is only its current address.</li>
 *   <li>Hosts seen without a MAC (routed VLAN) take it from the router's ARP table;
 *       if there is none, they are skipped: a MAC is never invented.</li>
 *   <li>When a device takes an IP, any other device still holding that IP loses it, so
 *       stale duplicates can no longer break a scan. A legacy placeholder device at
 *       that IP is merged into the real one, keeping what the user entered.</li>
 *   <li>Devices not seen in this scan are marked offline.</li>
 * </ul>
 */
@Service
public class DiscoveredHostReconciler {

    private static final Logger log = LoggerFactory.getLogger(DiscoveredHostReconciler.class);

    private final DeviceRepository deviceRepository;
    private final ScanResultRepository scanResultRepository;
    private final MacVendorService macVendorService;
    private final DeviceIdentificationService identificationService;

    public DiscoveredHostReconciler(DeviceRepository deviceRepository, ScanResultRepository scanResultRepository,
                                    MacVendorService macVendorService,
                                    DeviceIdentificationService identificationService) {
        this.deviceRepository = deviceRepository;
        this.scanResultRepository = scanResultRepository;
        this.macVendorService = macVendorService;
        this.identificationService = identificationService;
    }

    public record Entry(Device device, boolean isNew, String ip, String hostname, String vendor) {
    }

    public record Result(List<Entry> entries, List<String> skippedWithoutMac) {
    }

    @Transactional
    public Result reconcile(List<DiscoveredHost> hosts, Map<String, String> arpTable) {
        List<Entry> entries = new ArrayList<>();
        List<String> skipped = new ArrayList<>();
        Set<String> seenIps = new HashSet<>();
        Set<String> seenMacs = new HashSet<>();
        Set<Long> seenDeviceIds = new HashSet<>();

        for (DiscoveredHost host : hosts) {
            String ip = host.ip();
            if (ip == null || ip.isBlank() || !seenIps.add(ip)) {
                continue;
            }
            String mac = resolveMac(host, arpTable);
            if (mac == null) {
                skipped.add(ip);
                continue;
            }
            if (!seenMacs.add(mac)) {
                continue;
            }
            Entry entry = upsert(host, ip, mac);
            seenDeviceIds.add(entry.device().getId());
            entries.add(entry);
        }

        markOthersOffline(seenDeviceIds);
        if (!skipped.isEmpty()) {
            log.info("{} hosts answered but have no known MAC (routed VLAN without SNMP data): {}",
                    skipped.size(), skipped);
        }
        return new Result(entries, skipped);
    }

    private String resolveMac(DiscoveredHost host, Map<String, String> arpTable) {
        String mac = host.mac();
        if (mac == null || mac.isBlank()) {
            mac = arpTable.get(host.ip());
        }
        return mac == null || mac.isBlank() ? null : NetworkUtils.normalizeMacAddress(mac.trim());
    }

    private Entry upsert(DiscoveredHost host, String ip, String mac) {
        Optional<Device> existing = deviceRepository.findByMacAddress(mac);
        Device device = existing.orElseGet(() -> {
            Device d = new Device();
            d.setMacAddress(mac);
            d.setKnown(false);
            return d;
        });
        boolean isNew = existing.isEmpty();

        claimIp(device, ip);

        device.setIpAddress(ip);
        if (host.hostname() != null && !host.hostname().isBlank()) {
            device.setHostname(host.hostname());
        }
        String vendor = host.vendor() != null && !host.vendor().isBlank()
                ? host.vendor() : macVendorService.lookupVendor(mac);
        device.setVendor(vendor);
        if (device.getDeviceType() == null || device.getDeviceType() == DeviceType.UNKNOWN) {
            device.setDeviceType(identificationService.identifyDeviceType(device));
        }
        device.setOnline(true);
        device.setLastSeen(LocalDateTime.now());
        device = deviceRepository.save(device);
        return new Entry(device, isNew, ip, host.hostname(), vendor);
    }

    /** Takes {@code ip} away from every other device; merges legacy placeholders into {@code owner}. */
    private void claimIp(Device owner, String ip) {
        for (Device other : deviceRepository.findAllByIpAddress(ip)) {
            if (Objects.equals(other.getId(), owner.getId()) && owner.getId() != null) {
                continue;
            }
            if (PlaceholderDeviceCleanup.isPlaceholder(other.getMacAddress(), other.getIpAddress())) {
                mergeUserData(other, owner);
                scanResultRepository.deleteByDeviceId(other.getId());
                deviceRepository.delete(other);
                deviceRepository.flush();
                log.info("Merged placeholder {} into {} at {}", other.getMacAddress(), owner.getMacAddress(), ip);
            } else {
                other.setIpAddress(null);
                other.setOnline(false);
            }
        }
    }

    private static void mergeUserData(Device from, Device to) {
        if (isBlank(to.getCustomName())) {
            to.setCustomName(from.getCustomName());
        }
        if (isBlank(to.getNotes())) {
            to.setNotes(from.getNotes());
        }
        if (isBlank(to.getServiceUrl())) {
            to.setServiceUrl(from.getServiceUrl());
        }
        to.setTrusted(to.isTrusted() || from.isTrusted());
        to.setKnown(to.isKnown() || from.isKnown());
        to.setPinned(to.isPinned() || from.isPinned());
        if (to.getDeviceType() == null || to.getDeviceType() == DeviceType.UNKNOWN) {
            to.setDeviceType(from.getDeviceType());
        }
        if (from.getFirstSeen() != null && (to.getFirstSeen() == null || from.getFirstSeen().isBefore(to.getFirstSeen()))) {
            to.setFirstSeen(from.getFirstSeen());
        }
        for (DeviceServiceUrl url : List.copyOf(from.getServiceUrls())) {
            to.addServiceUrl(new DeviceServiceUrl(to, url.getAlias(), url.getUrl()));
        }
        from.getServiceUrls().clear();
    }

    private void markOthersOffline(Set<Long> seenDeviceIds) {
        for (Device device : deviceRepository.findByOnlineTrue()) {
            if (!seenDeviceIds.contains(device.getId())) {
                device.setOnline(false);
            }
        }
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }
}
