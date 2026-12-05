package com.k2so.watcher.dto;

/** Fields of the admin "service" form. */
public record ServiceForm(String name, String url, String publicUrl, String iconKey, Boolean enabled) {

    public boolean isEnabled() {
        return enabled == null || enabled;
    }
}
