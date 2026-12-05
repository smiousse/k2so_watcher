package com.k2so.watcher.util;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The networks a scan covers, configured as a comma-separated list of IPv4 CIDRs
 * (e.g. {@code 10.40.30.128/25,10.40.30.0/25}). Each range is scanned separately, so a
 * VLAN the scanner sits on gets a layer-2 scan and a routed VLAN gets a routed one.
 * Ranges are validated strictly because they end up as scanner command arguments.
 */
public final class ScanRanges {

    private static final Pattern CIDR = Pattern.compile("^(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})/(\\d{1,2})$");
    private static final int MIN_PREFIX = 16;

    private ScanRanges() {
    }

    public static List<String> parse(String value) {
        Set<String> ranges = new LinkedHashSet<>();
        for (String part : (value == null ? "" : value).split(",")) {
            String range = part.trim();
            if (range.isEmpty()) {
                continue;
            }
            validate(range);
            ranges.add(range);
        }
        if (ranges.isEmpty()) {
            throw new IllegalArgumentException("No network range configured to scan");
        }
        return new ArrayList<>(ranges);
    }

    public static boolean contains(String cidr, String ip) {
        validate(cidr);
        String[] parts = cidr.split("/");
        int prefix = Integer.parseInt(parts[1]);
        long mask = prefix == 0 ? 0 : (0xFFFFFFFFL << (32 - prefix)) & 0xFFFFFFFFL;
        return (toLong(parts[0]) & mask) == (toLong(ip) & mask);
    }

    private static void validate(String range) {
        Matcher m = CIDR.matcher(range);
        boolean ok = m.matches();
        for (int i = 1; ok && i <= 4; i++) {
            ok = Integer.parseInt(m.group(i)) <= 255;
        }
        if (ok) {
            int prefix = Integer.parseInt(m.group(5));
            ok = prefix >= MIN_PREFIX && prefix <= 32;
        }
        if (!ok) {
            throw new IllegalArgumentException("Invalid network range '" + range
                    + "': expected IPv4 CIDR like 10.40.30.0/25 (prefix /" + MIN_PREFIX + " to /32)");
        }
    }

    private static long toLong(String ip) {
        long value = 0;
        for (String octet : ip.split("\\.")) {
            value = (value << 8) | Integer.parseInt(octet);
        }
        return value;
    }
}
