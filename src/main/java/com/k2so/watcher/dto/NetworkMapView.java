package com.k2so.watcher.dto;

import java.util.List;

/**
 * Everything the dashboard network map needs, serialised to JSON in the page and
 * served by /api/network/map for live updates.
 */
public record NetworkMapView(List<Node> nodes, List<Vlan> vlans, Vpn vpn, Summary summary) {

    /**
     * One device. {@code parentId} is null only for the router; {@code parentInferred}
     * says it was guessed (VLAN rule) rather than set. {@code vlan} is null when the IP is
     * in no configured VLAN.
     */
    public record Node(long id, String name, String ip, String mac, String vendor, String type, String typeLabel,
                       String role, Long parentId, boolean parentInferred, String link, String vlan,
                       boolean online, boolean known, boolean stale, String lastSeen) {
    }

    public record Vlan(String name, int id, String cidr) {
    }

    public record Vpn(String name, List<String> peers) {
    }

    public record Summary(int online, int total, int unknownOnline) {
    }
}
