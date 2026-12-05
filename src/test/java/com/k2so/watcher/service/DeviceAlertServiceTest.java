package com.k2so.watcher.service;

import com.k2so.watcher.model.Device;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class DeviceAlertServiceTest {

    private HomeAssistantNotifier notifier;
    private final List<HomeAssistantNotifier.Notification> sent = new ArrayList<>();
    private MutableClock clock;
    private DeviceAlertService alerts;

    static final class MutableClock extends Clock {
        Instant now = Instant.parse("2026-12-05T12:00:00Z");

        @Override public ZoneOffset getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(java.time.ZoneId zone) { return this; }
        @Override public Instant instant() { return now; }
    }

    @BeforeEach
    void setUp() {
        notifier = mock(HomeAssistantNotifier.class);
        when(notifier.isConfigured()).thenReturn(true);
        when(notifier.send(any())).thenAnswer(inv -> {
            sent.add(inv.getArgument(0));
            return new HomeAssistantNotifier.Result(true, "sent");
        });
        clock = new MutableClock();
        alerts = new DeviceAlertService(notifier, Runnable::run, clock, "http://10.40.30.250:8080/");
    }

    private static final java.time.LocalDateTime LONG_AGO = java.time.LocalDateTime.of(2026, 12, 1, 2, 0);

    private static DiscoveredHostReconciler.Entry entry(long id, String mac, String ip, boolean known,
                                                         boolean isNew, boolean cameOnline) {
        return entry(id, mac, ip, known, isNew, cameOnline, isNew ? null : LONG_AGO);
    }

    private static DiscoveredHostReconciler.Entry entry(long id, String mac, String ip, boolean known,
                                                         boolean isNew, boolean cameOnline,
                                                         java.time.LocalDateTime previousSeen) {
        Device d = new Device();
        d.setId(id);
        d.setMacAddress(mac);
        d.setIpAddress(ip);
        d.setKnown(known);
        d.setVendor("Private (randomized MAC)");
        return new DiscoveredHostReconciler.Entry(d, isNew, ip, null, d.getVendor(), cameOnline, previousSeen);
    }

    @Test
    void newDeviceIsAnnouncedWithALinkToItsPage() {
        alerts.onScan(List.of(entry(544, "2A:7A:35:10:28:8B", "10.40.30.57", false, true, true)));

        assertEquals(1, sent.size());
        HomeAssistantNotifier.Notification n = sent.get(0);
        assertTrue(n.title().contains("New device"), n.title());
        assertTrue(n.message().contains("10.40.30.57"));
        assertTrue(n.message().contains("2A:7A:35:10:28:8B"));
        assertEquals("http://10.40.30.250:8080/devices/544", n.url());
    }

    @Test
    void unknownDeviceComingBackOnlineIsAnnounced() {
        alerts.onScan(List.of(entry(9, "E0:D8:C4:13:8E:E4", "10.40.30.33", false, false, true)));

        assertEquals(1, sent.size());
        assertTrue(sent.get(0).title().contains("Unknown device"), sent.get(0).title());
    }

    @Test
    void knownDevicesAndDevicesAlreadyOnlineStayQuiet() {
        alerts.onScan(List.of(
                entry(1, "30:DE:4B:F7:E5:58", "10.40.30.130", true, false, true),
                entry(2, "2A:7A:35:10:28:8B", "10.40.30.57", false, false, false)));

        assertTrue(sent.isEmpty());
    }

    @Test
    void sameDeviceIsAnnouncedAtMostOnceEveryTwelveHours() {
        DiscoveredHostReconciler.Entry e = entry(9, "E0:D8:C4:13:8E:E4", "10.40.30.33", false, false, true);
        alerts.onScan(List.of(e));
        clock.now = clock.now.plus(Duration.ofHours(6));
        alerts.onScan(List.of(e));
        clock.now = clock.now.plus(Duration.ofHours(7));
        alerts.onScan(List.of(e));

        assertEquals(2, sent.size());
    }

    @Test
    void severalDevicesInOneScanMakeOneNotification() {
        List<DiscoveredHostReconciler.Entry> many = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            many.add(entry(100 + i, String.format("AA:BB:CC:00:00:%02d", i), "10.40.30." + (60 + i), false, true, true));
        }
        alerts.onScan(many);

        assertEquals(1, sent.size());
        HomeAssistantNotifier.Notification n = sent.get(0);
        assertTrue(n.title().contains("8"), n.title());
        assertTrue(n.message().contains("and 3 more"), n.message());
        assertEquals("http://10.40.30.250:8080/devices?filter=unknown", n.url());
    }

    @Test
    void nothingIsSentWhenHomeAssistantIsNotConfigured() {
        when(notifier.isConfigured()).thenReturn(false);

        alerts.onScan(List.of(entry(544, "2A:7A:35:10:28:8B", "10.40.30.57", false, true, true)));

        verify(notifier, never()).send(any());
    }

    @Test
    void noLinkWithoutBaseUrl() {
        DeviceAlertService noBase = new DeviceAlertService(notifier, Runnable::run, clock, "");

        noBase.onScan(List.of(entry(544, "2A:7A:35:10:28:8B", "10.40.30.57", false, true, true)));

        assertNull(sent.get(0).url());
    }

    @Test
    void aFailingNotifierNeverBreaksTheScan() {
        doThrow(new IllegalStateException("boom")).when(notifier).send(any());

        assertDoesNotThrow(() -> alerts.onScan(List.of(entry(544, "2A:7A:35:10:28:8B", "10.40.30.57", false, true, true))));
    }

    @Test
    void failedSendIsRetriedAtTheNextScan() {
        doReturn(new HomeAssistantNotifier.Result(false, "HTTP 401")).when(notifier).send(any());
        DiscoveredHostReconciler.Entry e = entry(9, "E0:D8:C4:13:8E:E4", "10.40.30.33", false, false, true);
        alerts.onScan(List.of(e));

        doAnswer(inv -> {
            sent.add(inv.getArgument(0));
            return new HomeAssistantNotifier.Result(true, "sent");
        }).when(notifier).send(any());
        alerts.onScan(List.of(e));

        assertEquals(1, sent.size());
    }

    @Test
    void deviceThatOnlyMissedARecentScanStaysQuiet() {
        java.time.LocalDateTime tenMinutesAgo = java.time.LocalDateTime.of(2026, 12, 5, 11, 50);
        alerts.onScan(List.of(entry(9, "E0:D8:C4:13:8E:E4", "10.40.30.33", false, false, true, tenMinutesAgo)));

        assertTrue(sent.isEmpty());
    }

    @Test
    void manyDevicesBackAtOnceMakeOneSummaryInsteadOfAList() {
        List<DiscoveredHostReconciler.Entry> back = new ArrayList<>();
        for (int i = 0; i < 12; i++) {
            back.add(entry(200 + i, String.format("AA:BB:CC:00:01:%02d", i), "10.40.30." + (140 + i), false, false, true));
        }
        alerts.onScan(back);

        assertEquals(1, sent.size());
        assertTrue(sent.get(0).title().contains("12 devices back online"), sent.get(0).title());
    }
}
