package com.k2so.watcher.service;

import com.k2so.watcher.model.Device;
import com.k2so.watcher.repository.DeviceRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.autoconfigure.orm.jpa.TestEntityManager;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/** The summary comes from the database: restarts lose nothing, each device is reported once. */
@DataJpaTest
class PrivateMacDigestTest {

    @Autowired
    private DeviceRepository devices;
    @Autowired
    private TestEntityManager em;

    private HomeAssistantNotifier notifier;
    private final List<HomeAssistantNotifier.Notification> sent = new ArrayList<>();
    private DeviceAlertServiceTest.MutableClock clock;
    private LocalDateTime now;

    @BeforeEach
    void setUp() {
        notifier = mock(HomeAssistantNotifier.class);
        when(notifier.isConfigured()).thenReturn(true);
        doAnswer(inv -> {
            sent.add(inv.getArgument(0));
            return new HomeAssistantNotifier.Result(true, "sent");
        }).when(notifier).send(any());
        clock = new DeviceAlertServiceTest.MutableClock();
        clock.now = java.time.Instant.parse("2026-12-06T20:00:00Z");
        now = LocalDateTime.ofInstant(clock.now, ZoneOffset.UTC);
    }

    private PrivateMacDigest digest(String mode) {
        return new PrivateMacDigest(notifier, devices, clock, "http://10.40.30.250:8080", mode);
    }

    private Device device(String mac, boolean known, LocalDateTime firstSeen, LocalDateTime lastSeen) {
        Device d = new Device();
        d.setMacAddress(mac);
        d.setKnown(known);
        d.setFirstSeen(firstSeen);
        d = em.persistAndFlush(d);
        d.setLastSeen(lastSeen);
        return em.persistAndFlush(d);
    }

    private Device reload(Device d) {
        em.flush();
        em.clear();
        return devices.findById(d.getId()).orElseThrow();
    }

    @Test
    void confirmedNewPrivateDevicesMakeOneSummaryAndAreReportedOnce() {
        Device a = device("7A:CC:31:4E:9C:04", false, now.minusHours(5), now.minusHours(1));
        device("2A:7F:55:56:D6:40", false, now.minusHours(3), now.minusMinutes(5));

        digest("summary").sendSummary();
        digest("summary").sendSummary(); // e.g. after a restart: nothing repeated

        assertEquals(1, sent.size());
        HomeAssistantNotifier.Notification n = sent.get(0);
        assertTrue(n.title().contains("2 new private-MAC devices"), n.title());
        assertTrue(n.message().contains("7A:CC:31:4E:9C:04"));
        assertEquals("http://10.40.30.250:8080/devices?filter=unknown", n.url());
        assertNotNull(reload(a).getAlertedAt());
    }

    @Test
    void seenInOnlyOneScanIsLeftOut() {
        device("C6:1E:C1:CD:D0:C0", false, now.minusHours(2), now.minusHours(2));

        digest("summary").sendSummary();

        assertTrue(sent.isEmpty());
    }

    @Test
    void knownRealHardwareAndOldBacklogAreLeftOut() {
        device("62:1F:4A:D8:B8:C8", true, now.minusHours(5), now);          // marked known
        device("24:4C:AB:56:80:7E", false, now.minusHours(5), now);         // real vendor MAC
        device("DE:1C:AC:CE:86:72", false, now.minusDays(30), now);         // first seen long ago

        digest("summary").sendSummary();

        assertTrue(sent.isEmpty());
    }

    @Test
    void failedSummaryIsRetriedNextTime() {
        Device a = device("7A:CC:31:4E:9C:04", false, now.minusHours(5), now);
        doReturn(new HomeAssistantNotifier.Result(false, "HTTP 500")).when(notifier).send(any());
        digest("summary").sendSummary();
        assertNull(reload(a).getAlertedAt());

        doAnswer(inv -> {
            sent.add(inv.getArgument(0));
            return new HomeAssistantNotifier.Result(true, "sent");
        }).when(notifier).send(any());
        digest("summary").sendSummary();

        assertEquals(1, sent.size());
    }

    @Test
    void immediateAndOffModesSendNoSummary() {
        device("7A:CC:31:4E:9C:04", false, now.minusHours(5), now);

        digest("immediate").sendSummary();
        digest("off").sendSummary();

        assertTrue(sent.isEmpty());
    }

    @Test
    void immediateModeHandsOverConfirmedDevicesOnly() {
        Device confirmed = device("7A:CC:31:4E:9C:04", false, now.minusMinutes(30), now);
        Device once = device("C6:1E:C1:CD:D0:C0", false, now, now);
        PrivateMacDigest immediate = digest("immediate");

        List<DiscoveredHostReconciler.Entry> due = immediate.dueNow(List.of(
                DeviceAlertServiceTest.entry(confirmed, false, false), DeviceAlertServiceTest.entry(once, true, true)));

        assertEquals(1, due.size());
        assertEquals(confirmed.getId(), due.get(0).device().getId());
        assertTrue(digest("summary").dueNow(List.of(DeviceAlertServiceTest.entry(confirmed, false, false))).isEmpty());
    }

    @Test
    void typoInTheModeFallsBackToSummary() {
        device("7A:CC:31:4E:9C:04", false, now.minusHours(5), now);

        digest("sometimes").sendSummary();

        assertEquals(1, sent.size());
    }
}
