package com.k2so.watcher.util;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * The VLANs of the network, from {@code k2so.network.vlans}: comma separated
 * {@code name:id:cidr} entries, e.g. {@code LAN:1:10.40.30.0/25,IoT:50:10.40.30.128/25}.
 * A device's VLAN is the first one whose range holds its IP.
 */
@Component
public class VlanResolver {

    private static final Pattern IPV4 = Pattern.compile("\\d{1,3}(\\.\\d{1,3}){3}");

    public record Vlan(String name, int id, String cidr) {
    }

    private final List<Vlan> vlans;

    public VlanResolver(@Value("${k2so.network.vlans:}") String spec) {
        this.vlans = parse(spec);
    }

    private static List<Vlan> parse(String spec) {
        List<Vlan> result = new ArrayList<>();
        if (spec == null || spec.isBlank()) {
            return List.of();
        }
        for (String entry : spec.split(",")) {
            String trimmed = entry.trim();
            if (trimmed.isEmpty()) {
                continue;
            }
            String[] parts = trimmed.split(":");
            if (parts.length != 3) {
                throw new IllegalArgumentException("Invalid VLAN '" + trimmed + "': expected name:id:cidr");
            }
            int id;
            try {
                id = Integer.parseInt(parts[1].trim());
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException("Invalid VLAN id in '" + trimmed + "'", e);
            }
            String cidr = parts[2].trim();
            ScanRanges.contains(cidr, "0.0.0.0"); // validates the range
            result.add(new Vlan(parts[0].trim(), id, cidr));
        }
        return List.copyOf(result);
    }

    public List<Vlan> all() {
        return vlans;
    }

    public Optional<Vlan> forIp(String ip) {
        if (ip == null || !IPV4.matcher(ip).matches()) {
            return Optional.empty();
        }
        try {
            return vlans.stream().filter(v -> ScanRanges.contains(v.cidr(), ip)).findFirst();
        } catch (NumberFormatException e) {
            return Optional.empty();
        }
    }
}
