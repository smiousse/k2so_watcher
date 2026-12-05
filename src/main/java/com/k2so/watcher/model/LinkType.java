package com.k2so.watcher.model;

/** How a device reaches its parent in the network map. */
public enum LinkType {
    WIRED("Wired"),
    WIRELESS("Wi-Fi"),
    VIRTUAL("Virtual (VM or container)");

    private final String displayName;

    LinkType(String displayName) {
        this.displayName = displayName;
    }

    public String getDisplayName() {
        return displayName;
    }
}
