package com.k2so.watcher.discovery;

import java.util.Optional;

/** Asks a device for its own name. Empty when it does not answer. */
@FunctionalInterface
public interface HostnameResolver {
    Optional<String> resolve(String ip);
}
