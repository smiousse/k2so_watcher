package com.k2so.watcher.service;

import com.k2so.watcher.util.MacAddressLookup;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Vendor of a MAC address: the small built-in table first, then nmap's
 * {@code nmap-mac-prefixes} (installed with nmap in the Docker image). MACs with the
 * locally administered bit set are randomized (phones' private Wi-Fi addresses) and
 * have no vendor.
 */
@Service
public class MacVendorService {

    public static final String UNKNOWN = "Unknown";
    public static final String RANDOMIZED = "Private (randomized MAC)";

    private static final Logger logger = LoggerFactory.getLogger(MacVendorService.class);
    private static final Pattern MAC = Pattern.compile("[0-9A-F]{12}");
    private static final Pattern PREFIX_LINE = Pattern.compile("^([0-9A-Fa-f]{6,9})\\s+(.+)$");

    private final Path prefixesFile;
    private volatile Map<String, String> nmapPrefixes;

    public MacVendorService(@Value("${k2so.network.mac-prefixes-file:/usr/share/nmap/nmap-mac-prefixes}")
                            String prefixesFile) {
        this.prefixesFile = Path.of(prefixesFile);
    }

    public String lookupVendor(String macAddress) {
        String hex = macAddress == null ? "" : macAddress.replaceAll("[:\\-.]", "").toUpperCase(Locale.ROOT);
        if (!MAC.matcher(hex).matches()) {
            return UNKNOWN;
        }
        String builtIn = MacAddressLookup.lookupVendor(macAddress);
        if (!UNKNOWN.equals(builtIn)) {
            return builtIn;
        }
        Map<String, String> prefixes = nmapPrefixes();
        for (int len = 9; len >= 6; len--) {
            String vendor = prefixes.get(hex.substring(0, len));
            if (vendor != null) {
                return vendor;
            }
        }
        // second least significant bit of the first octet: locally administered
        if ((Integer.parseInt(hex.substring(0, 2), 16) & 0x02) != 0) {
            return RANDOMIZED;
        }
        return UNKNOWN;
    }

    private Map<String, String> nmapPrefixes() {
        Map<String, String> loaded = nmapPrefixes;
        if (loaded == null) {
            synchronized (this) {
                if (nmapPrefixes == null) {
                    nmapPrefixes = load(prefixesFile);
                }
                loaded = nmapPrefixes;
            }
        }
        return loaded;
    }

    private static Map<String, String> load(Path file) {
        if (!Files.isReadable(file)) {
            logger.info("No MAC prefix file at {}: vendors come from the built-in table only", file);
            return Map.of();
        }
        Map<String, String> map = new HashMap<>();
        try {
            for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
                var m = PREFIX_LINE.matcher(line.trim());
                if (m.matches()) {
                    map.put(m.group(1).toUpperCase(Locale.ROOT), m.group(2).trim());
                }
            }
        } catch (IOException e) {
            logger.warn("Could not read MAC prefix file {}: {}", file, e.getMessage());
            return Map.of();
        }
        logger.info("Loaded {} MAC prefixes from {}", map.size(), file);
        return Map.copyOf(map);
    }
}
