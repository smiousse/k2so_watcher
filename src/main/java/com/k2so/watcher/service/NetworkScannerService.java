package com.k2so.watcher.service;

import com.k2so.watcher.discovery.HostnameDiscovery;
import com.k2so.watcher.dto.DiscoveredHost;
import com.k2so.watcher.model.*;
import com.k2so.watcher.repository.DeviceRepository;
import com.k2so.watcher.repository.NetworkScanRepository;
import com.k2so.watcher.repository.ScanResultRepository;
import com.k2so.watcher.util.NetworkUtils;
import com.k2so.watcher.util.ScanRanges;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Service
public class NetworkScannerService {

    private static final Logger logger = LoggerFactory.getLogger(NetworkScannerService.class);

    private final DeviceRepository deviceRepository;
    private final NetworkScanRepository networkScanRepository;
    private final ScanResultRepository scanResultRepository;
    private final DiscoveredHostReconciler reconciler;
    private final SnmpArpTableSource snmpArpTableSource;
    private final DeviceAlertService deviceAlertService;
    private final HostnameDiscovery hostnameDiscovery;

    @Value("${k2so.network.scan-range:192.168.1.0/24}")
    private String defaultScanRange;

    @Value("${k2so.network.scanner-tool:arp-scan}")
    private String scannerTool;

    @Value("${k2so.network.scan-timeout:120}")
    private int scanTimeout;

    private final java.util.concurrent.atomic.AtomicBoolean scanInProgress =
            new java.util.concurrent.atomic.AtomicBoolean(false);

    /** Deep scans started automatically for new devices: at most 2 at once, queued. */
    private static final int MAX_AUTO_DEEP_SCANS_PER_RUN = 10;
    private final java.util.concurrent.ExecutorService autoDeepScans =
            java.util.concurrent.Executors.newFixedThreadPool(2, r -> {
                Thread t = new Thread(r, "auto-deep-scan");
                t.setDaemon(true);
                return t;
            });

    // Check if running as root (UID 0) - if so, don't need sudo
    private final boolean isRoot = System.getProperty("user.name").equals("root") ||
                                   "0".equals(System.getenv("EUID")) ||
                                   checkIfRoot();

    public NetworkScannerService(DeviceRepository deviceRepository,
                                  NetworkScanRepository networkScanRepository,
                                  ScanResultRepository scanResultRepository,
                                  DiscoveredHostReconciler reconciler,
                                  SnmpArpTableSource snmpArpTableSource,
                                  DeviceAlertService deviceAlertService,
                                  HostnameDiscovery hostnameDiscovery) {
        this.deviceRepository = deviceRepository;
        this.networkScanRepository = networkScanRepository;
        this.scanResultRepository = scanResultRepository;
        this.reconciler = reconciler;
        this.snmpArpTableSource = snmpArpTableSource;
        this.deviceAlertService = deviceAlertService;
        this.hostnameDiscovery = hostnameDiscovery;
    }

    public boolean isScanInProgress() {
        return scanInProgress.get();
    }

    /**
     * Starts a scan in the background. Not transactional on purpose: the scan row is
     * committed by save() before the scan thread looks it up. Only one scan at a time,
     * whoever starts it (scheduler, button, API).
     */
    public NetworkScan startScan(String scanType) {
        if (!scanInProgress.compareAndSet(false, true)) {
            throw new IllegalStateException("A scan is already in progress");
        }
        try {
            NetworkScan scan = new NetworkScan();
            scan.setScanType(scanType);
            scan.setNetworkRange(defaultScanRange);
            scan.setStatus("RUNNING");
            scan = networkScanRepository.save(scan);

            final Long scanId = scan.getId();
            new Thread(() -> performScan(scanId), "network-scan").start();
            return scan;
        } catch (RuntimeException e) {
            scanInProgress.set(false);
            throw e;
        }
    }

    private void performScan(Long scanId) {
        StringBuilder scanLog = new StringBuilder();
        try {
            NetworkScan scan = networkScanRepository.findById(scanId).orElse(null);
            if (scan == null) {
                logger.error("Scan not found: {}", scanId);
                return;
            }

            List<String> ranges = ScanRanges.parse(scan.getNetworkRange());
            logger.info("Starting network scan {} on {}", scanId, ranges);

            List<DiscoveredHost> discovered = new ArrayList<>();
            for (String range : ranges) {
                discovered.addAll(scanRange(scan, range, scanLog));
            }

            Map<String, String> arpTable = snmpArpTableSource.fetch();
            if (snmpArpTableSource.isEnabled()) {
                scanLog.append("\n--- Router ARP table (SNMP): ").append(arpTable.size()).append(" entries ---\n");
            }

            DiscoveredHostReconciler.Result result = reconciler.reconcile(discovered, arpTable);
            // ask nameless devices for their name, so results and alerts can show it
            List<DiscoveredHostReconciler.Entry> entries = hostnameDiscovery.fillMissingNames(result.entries());
            int newDevices = 0;
            for (DiscoveredHostReconciler.Entry entry : entries) {
                ScanResult row = new ScanResult();
                row.setNetworkScan(scan);
                row.setDevice(entry.device());
                row.setMacAddress(entry.device().getMacAddress());
                row.setIpAddress(entry.ip());
                row.setHostname(entry.hostname());
                row.setVendor(entry.vendor());
                row.setNewDevice(entry.isNew());
                scanResultRepository.save(row);
                if (entry.isNew()) {
                    newDevices++;
                    if (newDevices <= MAX_AUTO_DEEP_SCANS_PER_RUN) {
                        logger.info("Queueing deep scan for new device {} ({})", entry.device().getId(), entry.ip());
                        autoDeepScans.submit(() -> performDeepScan(entry.device().getId()));
                    }
                }
            }
            deviceAlertService.onScan(entries);
            if (!result.skippedWithoutMac().isEmpty()) {
                scanLog.append("\n--- Answered without a known MAC (not recorded) ---\n")
                        .append(String.join("\n", result.skippedWithoutMac())).append("\n");
            }

            if (newDevices > MAX_AUTO_DEEP_SCANS_PER_RUN) {
                scanLog.append("\n").append(newDevices - MAX_AUTO_DEEP_SCANS_PER_RUN)
                        .append(" new devices not deep-scanned automatically (limit per scan); use Deep Scan on the device page\n");
            }
            scan.setScanLog(scanLog.toString());
            scan.setStatus("COMPLETED");
            scan.setCompletedAt(LocalDateTime.now());
            scan.setDevicesFound(result.entries().size());
            scan.setNewDevices(newDevices);
            networkScanRepository.save(scan);

            logger.info("Scan completed: {} devices, {} new, {} without MAC",
                    result.entries().size(), newDevices, result.skippedWithoutMac().size());

        } catch (Exception e) {
            logger.error("Error during network scan", e);
            NetworkScan scan = networkScanRepository.findById(scanId).orElse(null);
            if (scan != null) {
                scan.setStatus("FAILED");
                // Truncate error message to fit in the column (max 1000 chars)
                String errorMsg = e.getMessage();
                if (errorMsg != null && errorMsg.length() > 1000) {
                    errorMsg = errorMsg.substring(0, 997) + "...";
                }
                scan.setErrorMessage(errorMsg);
                scan.setScanLog(scanLog.toString());
                scan.setCompletedAt(LocalDateTime.now());
                networkScanRepository.save(scan);
            }
        } finally {
            scanInProgress.set(false);
        }
    }

    private List<DiscoveredHost> scanRange(NetworkScan scan, String range, StringBuilder scanLog) {
        List<Map<String, String>> hosts;
        // arp-scan only works on a subnet this host is attached to; routed ranges need nmap
        boolean local = isLocalRange(range);
        if (local && NetworkUtils.isToolAvailable("arp-scan") && "arp-scan".equals(scannerTool)) {
            scan.setScannerTool("arp-scan");
            hosts = scanWithArpScan(range, scanLog);
        } else if (NetworkUtils.isToolAvailable("nmap")) {
            scan.setScannerTool("nmap");
            hosts = scanWithNmap(range, scanLog);
        } else {
            scan.setScannerTool("ping");
            hosts = scanWithPing(range, scanLog);
        }
        return hosts.stream()
                .map(h -> new DiscoveredHost(h.get("ip"), h.get("mac"), h.get("hostname"), h.get("vendor")))
                .toList();
    }

    private List<Map<String, String>> scanWithArpScan(String networkRange, StringBuilder scanLog) {
        List<Map<String, String>> hosts = new ArrayList<>();

        try {
            // Use the configured network range instead of --localnet to ensure full range scan
            List<String> command = buildCommand("arp-scan", networkRange);
            scanLog.append("Command: ").append(String.join(" ", command)).append("\n");
            scanLog.append("Network range: ").append(networkRange).append("\n");
            scanLog.append("---\n");

            ProcessBuilder pb = new ProcessBuilder(command);
            pb.redirectErrorStream(true);
            Process process = pb.start();

            try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream()))) {
                String line;
                Pattern pattern = Pattern.compile("(\\d+\\.\\d+\\.\\d+\\.\\d+)\\s+([0-9a-fA-F:]+)\\s+(.*)");

                while ((line = reader.readLine()) != null) {
                    scanLog.append(line).append("\n");
                    Matcher matcher = pattern.matcher(line);
                    if (matcher.find()) {
                        Map<String, String> host = new HashMap<>();
                        host.put("ip", matcher.group(1));
                        host.put("mac", matcher.group(2));
                        host.put("vendor", matcher.group(3).trim());
                        hosts.add(host);
                    }
                }
            }

            process.waitFor(scanTimeout, TimeUnit.SECONDS);

        } catch (Exception e) {
            logger.error("Error running arp-scan", e);
            scanLog.append("ERROR: ").append(e.getMessage()).append("\n");
        }

        // Try to resolve hostnames
        for (Map<String, String> host : hosts) {
            String hostname = resolveHostname(host.get("ip"));
            host.put("hostname", hostname);
        }

        return hosts;
    }

    private List<Map<String, String>> scanWithNmap(String networkRange, StringBuilder scanLog) {
        List<Map<String, String>> hosts = new ArrayList<>();

        try {
            List<String> command = buildCommand("nmap", "-sn", networkRange);
            scanLog.append("Command: ").append(String.join(" ", command)).append("\n");
            scanLog.append("Network range: ").append(networkRange).append("\n");
            scanLog.append("---\n");

            ProcessBuilder pb = new ProcessBuilder(command);
            pb.redirectErrorStream(true);
            Process process = pb.start();

            StringBuilder output = new StringBuilder();
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream()))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    output.append(line).append("\n");
                    scanLog.append(line).append("\n");
                }
            }

            process.waitFor(scanTimeout, TimeUnit.SECONDS);

            // Parse nmap output
            String[] blocks = output.toString().split("Nmap scan report for ");
            for (String block : blocks) {
                if (block.trim().isEmpty()) continue;

                String ip = NetworkUtils.extractIpFromLine(block);
                String mac = NetworkUtils.extractMacFromArpOutput(block);

                if (ip != null) {
                    Map<String, String> host = new HashMap<>();
                    host.put("ip", ip);
                    host.put("mac", mac != null ? mac : "");

                    // Extract hostname from block
                    String[] lines = block.split("\n");
                    if (lines.length > 0) {
                        String firstLine = lines[0].trim();
                        if (firstLine.contains("(")) {
                            String hostname = firstLine.substring(0, firstLine.indexOf("(")).trim();
                            host.put("hostname", hostname);
                        }
                    }

                    // Extract vendor from MAC Address line (e.g., "MAC Address: AA:BB:CC:DD:EE:FF (Vendor Name)")
                    for (String line : lines) {
                        if (line.contains("MAC Address:") && line.contains("(")) {
                            int start = line.indexOf("(") + 1;
                            int end = line.indexOf(")");
                            if (start > 0 && end > start) {
                                host.put("vendor", line.substring(start, end));
                            }
                            break;
                        }
                    }

                    // Add all discovered hosts, even without MAC (for cross-VLAN devices)
                    hosts.add(host);
                }
            }

        } catch (Exception e) {
            logger.error("Error running nmap", e);
            scanLog.append("ERROR: ").append(e.getMessage()).append("\n");
        }

        return hosts;
    }

    private List<Map<String, String>> scanWithPing(String networkRange, StringBuilder scanLog) {
        List<Map<String, String>> hosts = new ArrayList<>();
        List<String> ips = NetworkUtils.generateIpRange(networkRange);

        scanLog.append("Method: Ping sweep\n");
        scanLog.append("Network range: ").append(networkRange).append("\n");
        scanLog.append("Total addresses to scan: ").append(ips.size()).append("\n");
        scanLog.append("---\n");

        logger.info("Performing ping sweep on {} addresses", ips.size());

        for (String ip : ips) {
            if (NetworkUtils.isHostReachable(ip, 500)) {
                Map<String, String> host = new HashMap<>();
                host.put("ip", ip);
                host.put("hostname", resolveHostname(ip));

                // Try to get MAC from ARP cache
                String mac = getMacFromArpCache(ip);
                host.put("mac", mac != null ? mac : "");

                if (mac != null && !mac.isEmpty()) {
                    hosts.add(host);
                    scanLog.append("Found: ").append(ip).append(" - ").append(mac).append("\n");
                }
            }
        }

        return hosts;
    }

    private String getMacFromArpCache(String ip) {
        try {
            String output = NetworkUtils.executeCommand("arp", "-n", ip);
            return NetworkUtils.extractMacFromArpOutput(output);
        } catch (Exception e) {
            return null;
        }
    }

    private String resolveHostname(String ip) {
        try {
            java.net.InetAddress addr = java.net.InetAddress.getByName(ip);
            String hostname = addr.getHostName();
            if (!hostname.equals(ip)) {
                return hostname;
            }
        } catch (Exception e) {
            // Ignore
        }
        return null;
    }

    /** Latest manual and nightly scans; quick scans are left out (see ScanHistoryService). */
    public List<NetworkScan> getRecentScans(int limit) {
        return networkScanRepository.findByScanTypeNotOrderByStartedAtDesc(ScanHistoryService.QUICK,
                PageRequest.of(0, Math.max(1, limit)));
    }

    public Optional<NetworkScan> getScanById(Long id) {
        return networkScanRepository.findById(id);
    }

    public List<ScanResult> getScanResults(Long scanId) {
        return scanResultRepository.findByNetworkScanId(scanId);
    }

    /** Latest manual or nightly scan (quick scans are short-lived and not listed). */
    public Optional<NetworkScan> getLatestScan() {
        return networkScanRepository.findFirstByScanTypeNotOrderByStartedAtDesc(ScanHistoryService.QUICK);
    }

    /**
     * Performs an aggressive nmap scan on a specific device to discover open ports, OS, and services.
     * This is a blocking operation that can take several minutes.
     */
    @Transactional
    public void performDeepScan(Long deviceId) {
        Device device = deviceRepository.findById(deviceId).orElse(null);
        if (device == null || device.getIpAddress() == null) {
            logger.error("Cannot perform deep scan: device not found or no IP address");
            return;
        }

        String ip = device.getIpAddress();
        logger.info("Starting deep scan on device {} ({})", deviceId, ip);

        StringBuilder scanLog = new StringBuilder();
        scanLog.append("Deep Scan started at: ").append(LocalDateTime.now()).append("\n");
        scanLog.append("Target IP: ").append(ip).append("\n");
        scanLog.append("---\n");

        try {
            List<String> command = buildCommand("nmap", "-A", "-T4", ip);
            scanLog.append("Command: ").append(String.join(" ", command)).append("\n\n");

            ProcessBuilder pb = new ProcessBuilder(command);
            pb.redirectErrorStream(true);
            Process process = pb.start();

            StringBuilder output = new StringBuilder();
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream()))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    output.append(line).append("\n");
                    scanLog.append(line).append("\n");
                }
            }

            // Wait up to 5 minutes for aggressive scan
            boolean finished = process.waitFor(300, TimeUnit.SECONDS);
            if (!finished) {
                process.destroyForcibly();
                scanLog.append("\nWARNING: Scan timed out after 5 minutes\n");
            }

            String nmapOutput = output.toString();

            // Parse open ports
            StringBuilder ports = new StringBuilder();
            Pattern portPattern = Pattern.compile("(\\d+)/(tcp|udp)\\s+open\\s+(\\S+)\\s*(.*)");
            for (String line : nmapOutput.split("\n")) {
                Matcher matcher = portPattern.matcher(line);
                if (matcher.find()) {
                    if (ports.length() > 0) ports.append(", ");
                    ports.append(matcher.group(1))
                         .append("/").append(matcher.group(2))
                         .append(" (").append(matcher.group(3));
                    if (!matcher.group(4).isEmpty()) {
                        ports.append(" - ").append(matcher.group(4).trim());
                    }
                    ports.append(")");
                }
            }
            device.setOpenPorts(ports.toString());

            // Parse OS detection
            Pattern osPattern = Pattern.compile("OS details:\\s*(.+)");
            Matcher osMatcher = osPattern.matcher(nmapOutput);
            if (osMatcher.find()) {
                device.setDetectedOs(osMatcher.group(1).trim());
            } else {
                // Try alternative OS pattern
                Pattern osPattern2 = Pattern.compile("Running:\\s*(.+)");
                Matcher osMatcher2 = osPattern2.matcher(nmapOutput);
                if (osMatcher2.find()) {
                    device.setDetectedOs(osMatcher2.group(1).trim());
                }
            }

            // Update hostname if found and not already set
            Pattern hostnamePattern = Pattern.compile("Nmap scan report for ([^\\s]+)\\s*\\(");
            Matcher hostnameMatcher = hostnamePattern.matcher(nmapOutput);
            if (hostnameMatcher.find()) {
                String discoveredHostname = hostnameMatcher.group(1);
                if (device.getHostname() == null || device.getHostname().isEmpty()) {
                    device.setHostname(discoveredHostname);
                }
            }

            device.setDeepScanLog(scanLog.toString());
            device.setLastDeepScan(LocalDateTime.now());
            deviceRepository.save(device);

            logger.info("Deep scan completed for device {} ({})", deviceId, ip);

        } catch (Exception e) {
            logger.error("Error during deep scan of device {}", deviceId, e);
            scanLog.append("\nERROR: ").append(e.getMessage()).append("\n");
            device.setDeepScanLog(scanLog.toString());
            device.setLastDeepScan(LocalDateTime.now());
            deviceRepository.save(device);
        }
    }

    /**
     * Performs a deep scan asynchronously in a new thread.
     */
    /** True when one of this host's IPv4 addresses lies inside {@code range}. */
    static boolean isLocalRange(String range) {
        try {
            for (java.net.NetworkInterface nic : java.util.Collections.list(java.net.NetworkInterface.getNetworkInterfaces())) {
                for (java.net.InetAddress addr : java.util.Collections.list(nic.getInetAddresses())) {
                    if (addr instanceof java.net.Inet4Address && ScanRanges.contains(range, addr.getHostAddress())) {
                        return true;
                    }
                }
            }
        } catch (java.net.SocketException e) {
            logger.warn("Could not list network interfaces: {}", e.getMessage());
        }
        return false;
    }

    @jakarta.annotation.PreDestroy
    void stopAutoDeepScans() {
        autoDeepScans.shutdownNow();
    }

    public void performDeepScanAsync(Long deviceId) {
        new Thread(() -> performDeepScan(deviceId)).start();
    }

    private static boolean checkIfRoot() {
        try {
            Process process = new ProcessBuilder("id", "-u").start();
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream()))) {
                String uid = reader.readLine();
                return "0".equals(uid);
            }
        } catch (Exception e) {
            return false;
        }
    }

    private List<String> buildCommand(String... args) {
        List<String> command = new ArrayList<>();
        if (!isRoot) {
            command.add("sudo");
        }
        command.addAll(Arrays.asList(args));
        return command;
    }
}
