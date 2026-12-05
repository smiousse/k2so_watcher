package com.k2so.watcher.model;

/**
 * What kind of machine a {@link ServiceHost} is. Drives the node colour on the services map.
 */
public enum HostKind {
    DOCKER("Docker host"),
    PROXMOX("Proxmox"),
    HOME_ASSISTANT("Home Assistant"),
    OTHER("Other");

    private final String displayName;

    HostKind(String displayName) {
        this.displayName = displayName;
    }

    public String getDisplayName() {
        return displayName;
    }

    public static HostKind fromString(String value) {
        if (value == null) {
            return OTHER;
        }
        try {
            return HostKind.valueOf(value.trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            return OTHER;
        }
    }
}
