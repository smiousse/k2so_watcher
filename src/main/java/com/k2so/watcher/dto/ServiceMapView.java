package com.k2so.watcher.dto;

import java.util.List;

/**
 * Everything the dashboard services map needs, serialised to JSON in the page.
 */
public record ServiceMapView(List<Host> hosts, int serviceCount, int publicCount) {

    public record Host(long id, String name, String ip, String kind, String kindLabel, String iconUrl,
                       List<Service> services) {
    }

    public record Service(long id, String name, String url, String publicUrl, String iconUrl, String status) {
    }
}
