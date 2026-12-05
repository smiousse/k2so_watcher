package com.k2so.watcher.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.snmp4j.CommunityTarget;
import org.snmp4j.PDU;
import org.snmp4j.Snmp;
import org.snmp4j.mp.SnmpConstants;
import org.snmp4j.smi.Address;
import org.snmp4j.smi.GenericAddress;
import org.snmp4j.smi.OID;
import org.snmp4j.smi.OctetString;
import org.snmp4j.smi.VariableBinding;
import org.snmp4j.transport.DefaultUdpTransportMapping;
import org.snmp4j.util.DefaultPDUFactory;
import org.snmp4j.util.TreeEvent;
import org.snmp4j.util.TreeUtils;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Reads the router's ARP table over SNMPv2c (read-only). The router sees every VLAN,
 * so this gives the MAC address of hosts the scanner can only reach through routing.
 * Any failure yields an empty table: the scan then simply has fewer MACs.
 */
@Service
public class SnmpArpTableSource {

    private static final Logger log = LoggerFactory.getLogger(SnmpArpTableSource.class);

    /** ipNetToMediaPhysAddress: index is ifIndex.a.b.c.d, value is the MAC. */
    static final OID ARP_TABLE = new OID("1.3.6.1.2.1.4.22.1.2");
    private static final Pattern MAC = Pattern.compile("^([0-9A-F]{2}:){5}[0-9A-F]{2}$");

    private final boolean enabled;
    private final String host;
    private final String community;
    private final int timeoutMillis;

    public SnmpArpTableSource(@Value("${k2so.network.snmp.enabled:false}") boolean enabled,
                              @Value("${k2so.network.snmp.host:}") String host,
                              @Value("${k2so.network.snmp.community:}") String community,
                              @Value("${k2so.network.snmp.timeout-ms:2000}") int timeoutMillis) {
        this.enabled = enabled && !host.isBlank() && !community.isBlank();
        if (enabled && !this.enabled) {
            log.warn("SNMP is enabled but SNMP_HOST or SNMP_COMMUNITY is empty: routed hosts will have no MAC");
        }
        this.host = host.trim();
        this.community = community;
        this.timeoutMillis = timeoutMillis;
    }

    public boolean isEnabled() {
        return enabled;
    }

    /** IP to MAC (upper-case, colon separated). Empty when disabled or unreachable. */
    public Map<String, String> fetch() {
        if (!enabled) {
            return Map.of();
        }
        Map<String, String> table = new LinkedHashMap<>();
        try (Snmp snmp = new Snmp(new DefaultUdpTransportMapping())) {
            snmp.listen();
            List<TreeEvent> events = new TreeUtils(snmp, new DefaultPDUFactory(PDU.GETBULK))
                    .getSubtree(target(), ARP_TABLE);
            for (TreeEvent event : events) {
                if (event.isError()) {
                    log.warn("SNMP ARP walk of {} failed: {}", host, event.getErrorMessage());
                    return Map.of();
                }
                if (event.getVariableBindings() == null) {
                    continue;
                }
                for (VariableBinding vb : event.getVariableBindings()) {
                    String mac = vb.getVariable() instanceof OctetString octets
                            ? normaliseMac(octets.toHexString(':')) : null;
                    if (mac != null) {
                        table.put(ipFromOid(vb.getOid().toDottedString()), mac);
                    }
                }
            }
            log.debug("SNMP ARP table from {}: {} entries", host, table.size());
        } catch (IOException | RuntimeException e) {
            log.warn("Could not read ARP table from {} over SNMP: {}", host, e.getMessage());
            return Map.of();
        }
        return table;
    }

    private CommunityTarget<Address> target() {
        CommunityTarget<Address> target = new CommunityTarget<>(
                GenericAddress.parse("udp:" + host + "/161"), new OctetString(community));
        target.setVersion(SnmpConstants.version2c);
        target.setTimeout(timeoutMillis);
        target.setRetries(1);
        return target;
    }

    static String ipFromOid(String oid) {
        String[] parts = oid.split("\\.");
        int n = parts.length;
        return parts[n - 4] + "." + parts[n - 3] + "." + parts[n - 2] + "." + parts[n - 1];
    }

    static String normaliseMac(String raw) {
        if (raw == null) {
            return null;
        }
        String mac = raw.trim().toUpperCase(Locale.ROOT).replace('-', ':');
        if (!MAC.matcher(mac).matches() || mac.equals("00:00:00:00:00:00") || mac.equals("FF:FF:FF:FF:FF:FF")) {
            return null;
        }
        return mac;
    }
}
