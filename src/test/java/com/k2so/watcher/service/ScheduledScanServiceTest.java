package com.k2so.watcher.service;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

class ScheduledScanServiceTest {

    private final NetworkScannerService scanner = mock(NetworkScannerService.class);
    private final ScanHistoryService history = mock(ScanHistoryService.class);

    @Test
    void quickScanRunsAndPrunesOldQuickScans() {
        new ScheduledScanService(scanner, history, true).performQuickScan();

        verify(scanner).startScan("QUICK");
        verify(history).pruneQuickScans();
    }

    @Test
    void quickScanSkippedWhileAnotherScanRuns() {
        when(scanner.isScanInProgress()).thenReturn(true);

        new ScheduledScanService(scanner, history, true).performQuickScan();

        verify(scanner, never()).startScan(anyString());
    }

    @Test
    void nothingRunsWhenTheSchedulerIsOff() {
        ScheduledScanService off = new ScheduledScanService(scanner, history, false);
        off.performQuickScan();
        off.performScheduledScan();

        verify(scanner, never()).startScan(anyString());
    }

    @Test
    void nightlyScanIsAFullScheduledScan() {
        new ScheduledScanService(scanner, history, true).performScheduledScan();

        verify(scanner).startScan("SCHEDULED");
    }

    @Test
    void nightlyScanWaitsForARunningQuickScanInsteadOfSkipping() {
        when(scanner.isScanInProgress()).thenReturn(true, true, false);
        java.util.List<Long> waits = new java.util.ArrayList<>();

        new ScheduledScanService(scanner, history, true, waits::add).performScheduledScan();

        verify(scanner).startScan("SCHEDULED");
        assertEquals(2, waits.size());
    }

    @Test
    void nightlyScanGivesUpAfterTheWaitLimit() {
        when(scanner.isScanInProgress()).thenReturn(true);

        new ScheduledScanService(scanner, history, true, ms -> { }).performScheduledScan();

        verify(scanner, never()).startScan(anyString());
    }

    @Test
    void failedQuickScanStartSkipsPruning() {
        when(scanner.startScan("QUICK")).thenThrow(new IllegalStateException("A scan is already in progress"));

        new ScheduledScanService(scanner, history, true).performQuickScan();

        verify(history, never()).pruneQuickScans();
    }
}
