package com.k2so.watcher.dto;

/** One host as reported by a scanner. {@code mac} is empty for hosts behind a router. */
public record DiscoveredHost(String ip, String mac, String hostname, String vendor) {
}
