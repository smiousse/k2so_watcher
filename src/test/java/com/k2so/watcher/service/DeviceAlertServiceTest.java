package com.k2so.watcher.service;

import com.k2so.watcher.model.Device;
import com.k2so.watcher.repository.DeviceRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/** Immediate alerts: devices with a real (vendor) MAC. Private MACs go through PrivateMacDigest. */
class DeviceAlertServiceTest {

    private static final LocalDateTime LONG_AGO = LocalDateTime.of(2026, 12, 1, 2, 0);

    private HomeAssistantNotifier notifier;
    private final List<HomeAssistantNotifier.Notification> sent = new ArrayList<>();
    private MutableClock clock;
    private PrivateMacDigest digest;
    private DeviceAlertService alerts;

    static final class MutableClock extends Clock {
        Instant now = Instant.parse("2026-12-05T12:00:00Z");
        @Override public ZoneOffset getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() { return now; }
    }

    @BeforeEach
    void setUp() {
        notifier = mock(HomeAssistantNotifier.class);
        when(notifier.isConfigured()).thenReturn(true);
        doAnswer(inv -> {
            sent.add(inv.getArgument(0));
            return new HomeAssistantNotifier.Result(true, "sent");
        }).when(notifier).send(any());
        clock = new MutableClock();
        digest = spy(new PrivateMacDigest(notifier, mock(DeviceRepository.class), clock, "http://10.40.30.250:8080", "summary"));
        alerts = new DeviceAlertService(notifier, Runnable::run, clock, "http://10.40.30.250:8080/", digest);
    }

    static DiscoveredHostReconciler.Entry entry(long id, String mac, String ip, boolean known, boolean isNew,
                                                boolean cameOnline, LocalDateTime previousSeen) {
        Device d = new Device();
        d.setId(id);
        d.setMacAddress(mac);
        d.setIpAddress(ip);
        d.setKnown(known);
        d.setVendor("Acme Corp");
        return new DiscoveredHostReconciler.Entry(d, isNew, ip, null, d.getVendor(), cameOnline, previousSeen);
    }

    /** Entry for a device whose first/last sighting are already set (digest tests). */
    static DiscoveredHostReconciler.Entry entry(Device d, boolean isNew, boolean cameOnline) {
        return new DiscoveredHostReconciler.Entry(d, isNew, d.getIpAddress(), null, "Private (randomized MAC)", cameOnline,
                isNew ? null : LONG_AGO);
    }

    private static DiscoveredHostReconciler.Entry entry(long id, String mac, String ip, boolean known,
                                                        boolean isNew, boolean cameOnline) {
        return entry(id, mac, ip, known, isNew, cameOnline, isNew ? null : LONG_AGO);
    }

    @Test
    void newRealHardwareDeviceIsAnnouncedAtOnceWithALink() {
        alerts.onScan(List.of(entry(544, "24:4C:AB:56:80:7E", "10.40.30.142", false, true, true)));

        assertEquals(1, sent.size());
        HomeAssistantNotifier.Notification n = sent.get(0);
        assertTrue(n.title().contains("New device"), n.title());
        assertTrue(n.message().contains("10.40.30.142"));
        assertEquals("http://10.40.30.250:8080/devices/544", n.url());
    }

    @Test
    void newDeviceAlreadyKnownFromTheInventoryStaysQuiet() {
        alerts.onScan(List.of(entry(639, "24:4C:AB:56:80:7E", "10.40.30.52", true, true, true)));

        assertTrue(sent.isEmpty());
    }

    @Test
    void newPrivateMacDeviceIsNotAnnouncedAtOnce() {
        alerts.onScan(List.of(entry(640, "7A:CC:31:4E:9C:04", "10.40.30.54", false, true, true)));
        clock.now = clock.now.plus(Duration.ofMinutes(15));
        alerts.onScan(List.of(entry(640, "7A:CC:31:4E:9C:04", "10.40.30.54", false, false, false)));

        assertTrue(sent.isEmpty(), "goes to the evening summary instead");
    }

    @Test
    void unknownRealHardwareDeviceComingBackIsAnnounced() {
        alerts.onScan(List.of(entry(9, "E0:D8:C4:13:8E:E4", "10.40.30.33", false, false, true)));

        assertEquals(1, sent.size());
        assertTrue(sent.get(0).title().contains("Unknown device"), sent.get(0).title());
    }

    @Test
    void knownDevicesAndDevicesAlreadyOnlineStayQuiet() {
        alerts.onScan(List.of(
                entry(1, "30:DE:4B:F7:E5:58", "10.40.30.130", true, false, true),
                entry(2, "E0:D8:C4:13:8E:E4", "10.40.30.33", false, false, false)));

        assertTrue(sent.isEmpty());
    }

    @Test
    void deviceThatOnlyMissedARecentScanStaysQuiet() {
        LocalDateTime tenMinutesAgo = LocalDateTime.of(2026, 12, 5, 11, 50);
        alerts.onScan(List.of(entry(9, "E0:D8:C4:13:8E:E4", "10.40.30.33", false, false, true, tenMinutesAgo)));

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
            many.add(entry(100 + i, String.format("00:BB:CC:00:00:%02d", i), "10.40.30." + (60 + i), false, true, true));
        }
        alerts.onScan(many);

        assertEquals(1, sent.size());
        assertTrue(sent.get(0).title().contains("8"), sent.get(0).title());
        assertTrue(sent.get(0).message().contains("and 3 more"), sent.get(0).message());
    }

    @Test
    void manyDevicesBackAtOnceMakeOneSummaryInsteadOfAList() {
        List<DiscoveredHostReconciler.Entry> back = new ArrayList<>();
        for (int i = 0; i < 12; i++) {
            back.add(entry(200 + i, String.format("00:BB:CC:00:01:%02d", i), "10.40.30." + (140 + i), false, false, true));
        }
        alerts.onScan(back);

        assertEquals(1, sent.size());
        assertTrue(sent.get(0).title().contains("12 devices back online"), sent.get(0).title());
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
    void nothingIsSentWhenHomeAssistantIsNotConfigured() {
        when(notifier.isConfigured()).thenReturn(false);
        alerts.onScan(List.of(entry(544, "24:4C:AB:56:80:7E", "10.40.30.142", false, true, true)));

        verify(notifier, never()).send(any());
    }

    @Test
    void aFailingNotifierNeverBreaksTheScan() {
        doThrow(new IllegalStateException("boom")).when(notifier).send(any());

        assertDoesNotThrow(() -> alerts.onScan(List.of(entry(544, "24:4C:AB:56:80:7E", "10.40.30.142", false, true, true))));
    }

    @Test
    void privateMacInImmediateModeIsAnnouncedOnceConfirmedAndMarkedAlerted() {
        DeviceRepository repo = mock(DeviceRepository.class);
        PrivateMacDigest now = spy(new PrivateMacDigest(notifier, repo, clock, "", "immediate"));
        DeviceAlertService immediate = new DeviceAlertService(notifier, Runnable::run, clock, "", now);
        DiscoveredHostReconciler.Entry first = entry(640, "7A:CC:31:4E:9C:04", "10.40.30.54", false, true, true);
        first.device().setFirstSeen(LocalDateTime.of(2026, 12, 5, 12, 0));
        first.device().setLastSeen(LocalDateTime.of(2026, 12, 5, 12, 0));
        immediate.onScan(List.of(first));
        assertTrue(sent.isEmpty(), "first sighting waits for a second scan");

        first.device().setLastSeen(LocalDateTime.of(2026, 12, 5, 12, 15));
        immediate.onScan(List.of(entry(first.device(), false, false)));

        assertEquals(1, sent.size());
        verify(now).markAlerted(List.of(640L));
    }

    @Test
    void privateMacDeviceAlreadyReportedIsNotRepeated() {
        PrivateMacDigest now = new PrivateMacDigest(notifier, mock(DeviceRepository.class), clock, "", "immediate");
        DeviceAlertService immediate = new DeviceAlertService(notifier, Runnable::run, clock, "", now);
        DiscoveredHostReconciler.Entry steady = entry(637, "5E:BA:A8:AA:8F:4B", "10.40.30.61", false, false, false);
        steady.device().setFirstSeen(LocalDateTime.of(2026, 12, 5, 16, 0));
        steady.device().setLastSeen(LocalDateTime.of(2026, 12, 6, 8, 0));
        steady.device().setAlertedAt(LocalDateTime.of(2026, 12, 5, 20, 0));

        immediate.onScan(List.of(steady));

        assertTrue(sent.isEmpty());
    }
}
