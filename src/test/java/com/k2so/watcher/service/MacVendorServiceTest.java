package com.k2so.watcher.service;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;

class MacVendorServiceTest {

    @TempDir
    Path dir;

    private MacVendorService withPrefixes(String content) throws IOException {
        Path file = dir.resolve("nmap-mac-prefixes");
        Files.writeString(file, content);
        return new MacVendorService(file.toString());
    }

    @Test
    void builtInTableWinsFirst() throws IOException {
        MacVendorService vendors = withPrefixes("000393 Someone Else\n");
        assertEquals("Apple", vendors.lookupVendor("00:03:93:11:22:33"));
    }

    @Test
    void fallsBackToNmapPrefixes() throws IOException {
        MacVendorService vendors = withPrefixes("""
                # comment line
                30DE4B TP-Link Limited
                684A76 eero
                """);
        assertEquals("TP-Link Limited", vendors.lookupVendor("30:DE:4B:F7:E5:58"));
        assertEquals("eero", vendors.lookupVendor("68-4a-76-90-16-6d"));
    }

    @Test
    void longestNmapPrefixWins() throws IOException {
        MacVendorService vendors = withPrefixes("""
                70B3D5 IEEE Registration Authority
                70B3D5A1 Small Maker
                """);
        assertEquals("Small Maker", vendors.lookupVendor("70:B3:D5:A1:00:01"));
        assertEquals("IEEE Registration Authority", vendors.lookupVendor("70:B3:D5:B2:00:01"));
    }

    @Test
    void locallyAdministeredMacIsReportedAsRandomized() throws IOException {
        MacVendorService vendors = withPrefixes("");
        assertEquals(MacVendorService.RANDOMIZED, vendors.lookupVendor("72:2B:04:A7:5D:BD"));
        assertEquals(MacVendorService.RANDOMIZED, vendors.lookupVendor("2A:7A:35:10:28:8B"));
    }

    @Test
    void unknownWhenNothingMatchesOrFileMissing() {
        MacVendorService vendors = new MacVendorService(dir.resolve("absent").toString());
        assertEquals("Unknown", vendors.lookupVendor("14:B3:1F:08:9C:69"));
        assertEquals("Unknown", vendors.lookupVendor(null));
        assertEquals("Unknown", vendors.lookupVendor("garbage"));
    }
}
