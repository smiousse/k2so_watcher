package com.k2so.watcher.discovery;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.Optional;

/** Asks over mDNS first (Apple, printers, Cast, IoT), then NetBIOS (Windows). */
@Component
public class ProbingHostnameResolver implements HostnameResolver {

    private final MdnsNameProbe mdns;
    private final NetbiosNameProbe netbios;

    public ProbingHostnameResolver(@Value("${k2so.network.name-probe-timeout-ms:700}") int timeoutMs) {
        this.mdns = new MdnsNameProbe(5353, timeoutMs);
        this.netbios = new NetbiosNameProbe(137, timeoutMs);
    }

    @Override
    public Optional<String> resolve(String ip) {
        Optional<String> name = mdns.query(ip);
        return name.isPresent() ? name : netbios.query(ip);
    }
}
