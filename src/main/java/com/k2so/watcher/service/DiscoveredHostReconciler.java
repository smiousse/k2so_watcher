package com.k2so.watcher.service;

import com.k2so.watcher.dto.DiscoveredHost;
import com.k2so.watcher.model.Device;
import com.k2so.watcher.model.DeviceType;
import com.k2so.watcher.repository.DeviceRepository;
import com.k2so.watcher.repository.ScanResultRepository;
import com.k2so.watcher.util.NetworkUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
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
 *       stale duplicates can no longer break a scan. Nothing is merged by IP.</li>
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
    private final InventoryImportService inventory;

    public DiscoveredHostReconciler(DeviceRepository deviceRepository, ScanResultRepository scanResultRepository,
                                    MacVendorService macVendorService,
                                    DeviceIdentificationService identificationService) {
        this(deviceRepository, scanResultRepository, macVendorService, identificationService, null);
    }

    @Autowired
    public DiscoveredHostReconciler(DeviceRepository deviceRepository, ScanResultRepository scanResultRepository,
                                    MacVendorService macVendorService,
                                    DeviceIdentificationService identificationService,
                                    InventoryImportService inventory) {
        this.deviceRepository = deviceRepository;
        this.scanResultRepository = scanResultRepository;
        this.macVendorService = macVendorService;
        this.identificationService = identificationService;
        this.inventory = inventory;
    }

    /**
     * {@code cameOnline}: offline (or new) before this scan, online now.
     * {@code previousSeen}: when it was last seen before this scan (null for a new device).
     */
    public record Entry(Device device, boolean isNew, String ip, String hostname, String vendor,
                        boolean cameOnline, LocalDateTime previousSeen) {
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
                // Answered, but no MAC to identify it (e.g. SNMP unavailable): create nothing,
                // and do not mark whatever device holds this IP offline either.
                skipped.add(ip);
                deviceRepository.findAllByIpAddress(ip).forEach(d -> seenDeviceIds.add(d.getId()));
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
            if (inventory != null) {
                inventory.applyListed(d); // pre-identified (e.g. a phone's fixed private MAC): arrives known
            }
            return d;
        });
        boolean isNew = existing.isEmpty();
        boolean cameOnline = isNew || !device.isOnline();
        LocalDateTime previousSeen = isNew ? null : device.getLastSeen();

        claimIp(device, ip);

        device.setIpAddress(ip);
        if (host.hostname() != null && !host.hostname().isBlank()) {
            device.setHostname(host.hostname());
        }
        String vendor = vendorOf(host, mac);
        device.setVendor(vendor);
        if (device.getDeviceType() == null || device.getDeviceType() == DeviceType.UNKNOWN) {
            device.setDeviceType(identificationService.identifyDeviceType(device));
        }
        device.setOnline(true);
        device.setLastSeen(LocalDateTime.now());
        device = deviceRepository.save(device);
        return new Entry(device, isNew, ip, host.hostname(), vendor, cameOnline, previousSeen);
    }

    /**
     * Our vendor list (current Wireshark data) first; the scanner's own string (nmap's
     * years-old list) only when ours knows nothing, and never its "Unknown".
     */
    private String vendorOf(DiscoveredHost host, String mac) {
        String looked = macVendorService.lookupVendor(mac);
        if (!MacVendorService.UNKNOWN.equals(looked)) {
            return looked;
        }
        String scanned = host.vendor() == null ? "" : host.vendor().trim();
        // nmap and arp-scan print "(Unknown)" or "(Unknown: locally administered)"
        return scanned.isEmpty() || scanned.toLowerCase(Locale.ROOT).contains("unknown") ? looked : scanned;
    }

    /**
     * Takes {@code ip} away from every other device. Nothing is merged: an IP only says
     * where a device is now, so copying a name or a known/trusted flag from whoever had the
     * address before could hide a newcomer from the unknown-devices view.
     */
    private void claimIp(Device owner, String ip) {
        for (Device other : deviceRepository.findAllByIpAddress(ip)) {
            if (owner.getId() != null && Objects.equals(other.getId(), owner.getId())) {
                continue;
            }
            other.setIpAddress(null);
            other.setOnline(false);
        }
    }

    private void markOthersOffline(Set<Long> seenDeviceIds) {
        for (Device device : deviceRepository.findByOnlineTrue()) {
            if (!seenDeviceIds.contains(device.getId())) {
                device.setOnline(false);
            }
        }
    }
}
