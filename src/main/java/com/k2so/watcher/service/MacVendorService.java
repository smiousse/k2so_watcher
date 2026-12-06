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
 * Vendor of a MAC address, from the most current source to the oldest: Wireshark's
 * {@code manuf} list (downloaded when the Docker image is built), the small built-in
 * table, then nmap's {@code nmap-mac-prefixes} (installed with nmap). MACs with the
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
    private final Path manufFile;
    private volatile Map<String, String> nmapPrefixes;
    private volatile Map<String, String> manufPrefixes;

    public MacVendorService(@Value("${k2so.network.mac-prefixes-file:/usr/share/nmap/nmap-mac-prefixes}")
                            String prefixesFile,
                            @Value("${k2so.network.manuf-file:/usr/share/k2so/manuf}") String manufFile) {
        this.prefixesFile = Path.of(prefixesFile);
        this.manufFile = Path.of(manufFile);
    }

    /**
     * True for a locally administered MAC (second-lowest bit of the first octet): the
     * private, often rotating, addresses phones and laptops use on Wi-Fi.
     */
    public static boolean isRandomized(String macAddress) {
        String hex = macAddress == null ? "" : macAddress.replaceAll("[:\\-.]", "");
        if (hex.length() < 2 || !hex.substring(0, 2).matches("[0-9A-Fa-f]{2}")) {
            return false;
        }
        return (Integer.parseInt(hex.substring(0, 2), 16) & 0x02) != 0;
    }

    public String lookupVendor(String macAddress) {
        String hex = macAddress == null ? "" : macAddress.replaceAll("[:\\-.]", "").toUpperCase(Locale.ROOT);
        if (!MAC.matcher(hex).matches()) {
            return UNKNOWN;
        }
        String fromManuf = longestMatch(manufPrefixes(), hex);
        if (fromManuf != null) {
            return fromManuf;
        }
        String builtIn = MacAddressLookup.lookupVendor(macAddress);
        if (!UNKNOWN.equals(builtIn)) {
            return builtIn;
        }
        String fromNmap = longestMatch(nmapPrefixes(), hex);
        if (fromNmap != null) {
            return fromNmap;
        }
        // second least significant bit of the first octet: locally administered
        if ((Integer.parseInt(hex.substring(0, 2), 16) & 0x02) != 0) {
            return RANDOMIZED;
        }
        return UNKNOWN;
    }

    /** Longest registered prefix first: 36-bit (MA-S), 28-bit (MA-M), then 24-bit (MA-L). */
    private static String longestMatch(Map<String, String> prefixes, String hex) {
        for (int len = 9; len >= 6; len--) {
            String vendor = prefixes.get(hex.substring(0, len));
            if (vendor != null) {
                return vendor;
            }
        }
        return null;
    }

    private Map<String, String> manufPrefixes() {
        Map<String, String> loaded = manufPrefixes;
        if (loaded == null) {
            synchronized (this) {
                if (manufPrefixes == null) {
                    manufPrefixes = loadManuf(manufFile);
                }
                loaded = manufPrefixes;
            }
        }
        return loaded;
    }

    /**
     * Wireshark manuf: "64:9D:38    &lt;TAB&gt;Google &lt;TAB&gt;Google, Inc." (prefix padded with spaces),
     * or "00:55:DA:00/28 ..." and "00:1B:C5:00:00/36 ..." for the smaller blocks.
     */
    private static Map<String, String> loadManuf(Path file) {
        if (!Files.isReadable(file)) {
            logger.info("No Wireshark manuf file at {}: skipped", file);
            return Map.of();
        }
        Map<String, String> map = new HashMap<>();
        try {
            for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
                String trimmed = line.strip();
                if (trimmed.isEmpty() || trimmed.startsWith("#")) {
                    continue;
                }
                String[] f = trimmed.split("\t+");
                if (f.length < 2) {
                    continue;
                }
                String[] prefix = f[0].strip().split("/");
                String hex = prefix[0].replaceAll("[:\\-.]", "").toUpperCase(Locale.ROOT);
                int digits;
                try {
                    digits = prefix.length > 1 ? Integer.parseInt(prefix[1].trim()) / 4 : Math.min(hex.length(), 6);
                } catch (NumberFormatException e) {
                    continue; // one bad line, not the whole file
                }
                if (digits < 6 || digits > 9 || hex.length() < digits || !hex.matches("[0-9A-F]+")) {
                    continue;
                }
                map.put(hex.substring(0, digits), (f.length > 2 ? f[2] : f[1]).trim());
            }
        } catch (IOException e) {
            logger.warn("Could not read manuf file {}: {}", file, e.getMessage());
            return Map.of();
        }
        logger.info("Loaded {} MAC prefixes from {}", map.size(), file);
        return Map.copyOf(map);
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
