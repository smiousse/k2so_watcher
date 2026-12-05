package com.k2so.watcher.util;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class ScanRangesTest {

    @Test
    void parsesCommaSeparatedRanges() {
        assertEquals(List.of("10.40.30.128/25", "10.40.30.0/25"),
                ScanRanges.parse(" 10.40.30.128/25 , 10.40.30.0/25 "));
    }

    @Test
    void singleRangeStillWorks() {
        assertEquals(List.of("192.168.1.0/24"), ScanRanges.parse("192.168.1.0/24"));
    }

    @Test
    void dropsDuplicatesAndBlanks() {
        assertEquals(List.of("10.0.0.0/24"), ScanRanges.parse("10.0.0.0/24,,10.0.0.0/24"));
    }

    @Test
    void rejectsInvalidRange() {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> ScanRanges.parse("10.40.30.0/24,10.40.30.0/33"));
        assertTrue(e.getMessage().contains("10.40.30.0/33"));
        assertThrows(IllegalArgumentException.class, () -> ScanRanges.parse("10.40.30.0/24; rm -rf /"));
        assertThrows(IllegalArgumentException.class, () -> ScanRanges.parse(" "));
    }

    @Test
    void containsChecksMembership() {
        assertTrue(ScanRanges.contains("10.40.30.128/25", "10.40.30.250"));
        assertFalse(ScanRanges.contains("10.40.30.128/25", "10.40.30.40"));
        assertTrue(ScanRanges.contains("10.40.30.0/25", "10.40.30.127"));
    }
}
