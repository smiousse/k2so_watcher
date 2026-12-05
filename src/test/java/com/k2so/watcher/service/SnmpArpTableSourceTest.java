package com.k2so.watcher.service;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class SnmpArpTableSourceTest {

    @Test
    void ipComesFromTheLastFourSubIdentifiers() {
        assertEquals("10.40.30.47", SnmpArpTableSource.ipFromOid("1.3.6.1.2.1.4.22.1.2.12.10.40.30.47"));
    }

    @Test
    void macIsNormalisedToUpperCaseColons() {
        assertEquals("10:2C:6B:3C:C6:5C", SnmpArpTableSource.normaliseMac("10:2c:6b:3c:c6:5c"));
    }

    @Test
    void incompleteOrBroadcastEntriesAreIgnored() {
        assertNull(SnmpArpTableSource.normaliseMac("00:00:00:00:00:00"));
        assertNull(SnmpArpTableSource.normaliseMac("ff:ff:ff:ff:ff:ff"));
        assertNull(SnmpArpTableSource.normaliseMac("12:34"));
        assertNull(SnmpArpTableSource.normaliseMac(null));
    }

    @Test
    void disabledSourceReturnsEmptyTable() {
        SnmpArpTableSource source = new SnmpArpTableSource(false, "10.40.30.1", "", 2000);
        assertTrue(source.fetch().isEmpty());
    }

    @Test
    void unreachableRouterReturnsEmptyTableInsteadOfFailingTheScan() {
        SnmpArpTableSource source = new SnmpArpTableSource(true, "127.0.0.1", "nope", 300);
        assertTrue(source.fetch().isEmpty());
    }
}
