package com.k2so.watcher.model;

/** Where a device sits in the network map. */
public enum DeviceRole {
    ROUTER("Router"),
    ACCESS_POINT("Access point"),
    SWITCH("Switch"),
    SERVER("Server"),
    CLIENT("Client");

    private final String displayName;

    DeviceRole(String displayName) {
        this.displayName = displayName;
    }

    public String getDisplayName() {
        return displayName;
    }

    /** The role a device has when none was set: derived from its type. */
    public static DeviceRole defaultFor(DeviceType type) {
        if (type == null) {
            return CLIENT;
        }
        return switch (type) {
            case ROUTER -> ROUTER;
            case ACCESS_POINT -> ACCESS_POINT;
            case SWITCH -> SWITCH;
            case SERVER, NAS -> SERVER;
            default -> CLIENT;
        };
    }

    public boolean isInfrastructure() {
        return this == ROUTER || this == ACCESS_POINT || this == SWITCH;
    }
}
