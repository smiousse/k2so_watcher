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
        return new MacVendorService(file.toString(), dir.resolve("no-manuf").toString());
    }

    private MacVendorService withManuf(String manuf, String nmap) throws IOException {
        Path m = dir.resolve("manuf");
        Path n = dir.resolve("nmap-mac-prefixes");
        Files.writeString(m, manuf);
        Files.writeString(n, nmap);
        return new MacVendorService(n.toString(), m.toString());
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
        MacVendorService vendors = new MacVendorService(dir.resolve("absent").toString(), dir.resolve("absent2").toString());
        assertEquals("Unknown", vendors.lookupVendor("14:B3:1F:08:9C:69"));
        assertEquals("Unknown", vendors.lookupVendor(null));
        assertEquals("Unknown", vendors.lookupVendor("garbage"));
    }

    @Test
    void wiresharkManufWinsOverNmapAndUsesTheLongName() throws IOException {
        MacVendorService vendors = withManuf("""
                # Wireshark manuf
                64:9D:38         \tGoogle      \tGoogle, Inc.
                24:4C:AB\tEspressif
                70:B3:D5:A1:20/36\tSmallCo\tSmall Company Ltd
                00:55:DA:00/28   \tShinkoTechno\tShinko Technos co.,ltd.
                """, "649D38 Old Name\n");

        assertEquals("Google, Inc.", vendors.lookupVendor("64:9D:38:02:48:D3"));
        assertEquals("Espressif", vendors.lookupVendor("24:4C:AB:56:80:7E"));
        assertEquals("Small Company Ltd", vendors.lookupVendor("70:B3:D5:A1:2F:01"));
        assertEquals("Shinko Technos co.,ltd.", vendors.lookupVendor("00:55:DA:0F:12:34"));
    }

    @Test
    void nmapStillAnswersWhatManufDoesNotKnow() throws IOException {
        MacVendorService vendors = withManuf("64:9D:38\tGoogle\tGoogle, Inc.\n", "30DE4B TP-Link Limited\n");

        assertEquals("TP-Link Limited", vendors.lookupVendor("30:DE:4B:F7:E5:58"));
    }

    @Test
    void oneBadManufLineDoesNotDropTheWholeFile() throws IOException {
        MacVendorService vendors = withManuf("""
                00:11:22:00/xx\tBroken
                64:9D:38\tGoogle\tGoogle, Inc.
                """, "");

        assertEquals("Google, Inc.", vendors.lookupVendor("64:9D:38:02:48:D3"));
    }
}
