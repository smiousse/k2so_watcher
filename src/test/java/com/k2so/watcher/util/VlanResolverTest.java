package com.k2so.watcher.util;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class VlanResolverTest {

    private final VlanResolver vlans = new VlanResolver("LAN:1:10.40.30.0/25, IoT:50:10.40.30.128/25");

    @Test
    void parsesNameIdAndCidrInOrder() {
        assertEquals(2, vlans.all().size());
        assertEquals(new VlanResolver.Vlan("LAN", 1, "10.40.30.0/25"), vlans.all().get(0));
        assertEquals(new VlanResolver.Vlan("IoT", 50, "10.40.30.128/25"), vlans.all().get(1));
    }

    @Test
    void resolvesTheVlanFromTheIp() {
        assertEquals("LAN", vlans.forIp("10.40.30.40").orElseThrow().name());
        assertEquals("IoT", vlans.forIp("10.40.30.128").orElseThrow().name());
        assertEquals("IoT", vlans.forIp("10.40.30.250").orElseThrow().name());
    }

    @Test
    void ipOutsideEveryVlanOrMissingHasNone() {
        assertTrue(vlans.forIp("10.10.10.2").isEmpty());
        assertTrue(vlans.forIp(null).isEmpty());
        assertTrue(vlans.forIp("not-an-ip").isEmpty());
    }

    @Test
    void emptySpecMeansNoVlans() {
        assertTrue(new VlanResolver("").all().isEmpty());
        assertTrue(new VlanResolver(null).forIp("10.40.30.1").isEmpty());
    }

    @Test
    void rejectsAMalformedEntry() {
        assertThrows(IllegalArgumentException.class, () -> new VlanResolver("LAN:10.40.30.0/25"));
        assertThrows(IllegalArgumentException.class, () -> new VlanResolver("LAN:x:10.40.30.0/25"));
        assertThrows(IllegalArgumentException.class, () -> new VlanResolver("LAN:1:10.40.30.0/99"));
    }
}
