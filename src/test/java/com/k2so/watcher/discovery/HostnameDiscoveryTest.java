package com.k2so.watcher.discovery;

import com.k2so.watcher.model.Device;
import com.k2so.watcher.model.DeviceType;
import com.k2so.watcher.repository.DeviceRepository;
import com.k2so.watcher.service.DeviceIdentificationService;
import com.k2so.watcher.service.DiscoveredHostReconciler;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.autoconfigure.orm.jpa.TestEntityManager;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

@DataJpaTest
class HostnameDiscoveryTest {

    @Autowired
    private DeviceRepository devices;
    @Autowired
    private TestEntityManager em;

    private final List<String> asked = new ArrayList<>();
    private final MutableClock clock = new MutableClock();
    private HostnameDiscovery discovery;

    static final class MutableClock extends Clock {
        Instant now = Instant.parse("2026-12-05T14:00:00Z");
        @Override public ZoneOffset getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() { return now; }
    }

    private void answer(String ip, String name) {
        answers.put(ip, name);
    }

    private final java.util.Map<String, String> answers = new java.util.HashMap<>();

    @BeforeEach
    void setUp() {
        HostnameResolver resolver = ip -> {
            asked.add(ip);
            return Optional.ofNullable(answers.get(ip));
        };
        discovery = new HostnameDiscovery(resolver, devices, new DeviceIdentificationService(), clock);
    }

    private DiscoveredHostReconciler.Entry entry(String mac, String ip, String hostname, String customName) {
        Device d = new Device();
        d.setMacAddress(mac);
        d.setIpAddress(ip);
        d.setHostname(hostname);
        d.setCustomName(customName);
        d.setOnline(true);
        d = em.persistAndFlush(d);
        return new DiscoveredHostReconciler.Entry(d, true, ip, hostname, "Private (randomized MAC)", true, null);
    }

    @Test
    void namelessDeviceGetsItsHostnameAndATypeFromIt() {
        answer("10.40.30.52", "Marcels-iPad");
        DiscoveredHostReconciler.Entry e = entry("62:1F:4A:D8:B8:C8", "10.40.30.52", null, null);

        List<DiscoveredHostReconciler.Entry> out = discovery.fillMissingNames(List.of(e));

        assertEquals("Marcels-iPad", out.get(0).hostname());
        em.flush();
        em.clear();
        Device saved = devices.findByMacAddress("62:1F:4A:D8:B8:C8").orElseThrow();
        assertEquals("Marcels-iPad", saved.getHostname());
        assertEquals(DeviceType.TABLET, saved.getDeviceType());
    }

    @Test
    void devicesThatHaveAHostnameAreNotAsked() {
        DiscoveredHostReconciler.Entry e = entry("AA:00:00:00:00:01", "10.40.30.21", "PC-ELLIOT", null);

        discovery.fillMissingNames(List.of(e));

        assertTrue(asked.isEmpty());
    }

    @Test
    void customNameAndTypeSetByTheUserAreKept() {
        answer("10.40.30.55", "iPhone");
        DiscoveredHostReconciler.Entry e = entry("A6:27:1B:CC:DA:0A", "10.40.30.55", null, "Elliot's phone");
        e.device().setDeviceType(DeviceType.COMPUTER);
        em.persistAndFlush(e.device());

        discovery.fillMissingNames(List.of(e));

        em.flush();
        em.clear();
        Device saved = devices.findByMacAddress("A6:27:1B:CC:DA:0A").orElseThrow();
        assertEquals("Elliot's phone", saved.getCustomName());
        assertEquals("iPhone", saved.getHostname());
        assertEquals(DeviceType.COMPUTER, saved.getDeviceType());
    }

    @Test
    void silentDeviceIsAskedAgainOnlyAfterSixHours() {
        DiscoveredHostReconciler.Entry e = entry("AA:00:00:00:00:02", "10.40.30.76", null, null);

        discovery.fillMissingNames(List.of(e));
        clock.now = clock.now.plus(Duration.ofHours(1));
        discovery.fillMissingNames(List.of(e));
        clock.now = clock.now.plus(Duration.ofHours(6));
        discovery.fillMissingNames(List.of(e));

        assertEquals(2, asked.size());
    }

    @Test
    void aFailingResolverChangesNothing() {
        HostnameDiscovery broken = new HostnameDiscovery(ip -> {
            throw new IllegalStateException("socket");
        }, devices, new DeviceIdentificationService(), clock);
        DiscoveredHostReconciler.Entry e = entry("AA:00:00:00:00:03", "10.40.30.77", null, null);

        List<DiscoveredHostReconciler.Entry> out = assertDoesNotThrow(() -> broken.fillMissingNames(List.of(e)));

        assertNull(out.get(0).hostname());
    }

    @Test
    void oddCharactersAreCleanedFromAnswers() {
        answer("10.40.30.78", "Living\u0007Room TV\n");
        DiscoveredHostReconciler.Entry e = entry("AA:00:00:00:00:04", "10.40.30.78", null, null);

        assertEquals("LivingRoom TV", discovery.fillMissingNames(List.of(e)).get(0).hostname());
    }

    @Test
    void invisibleAndDirectionCharactersAreRemoved() {
        assertEquals("evilgnp.exe", HostnameDiscovery.clean("evil\u202Egnp.exe"));
        assertEquals("ab", HostnameDiscovery.clean("a\u200Bb\u2028"));
        String longName = "x".repeat(62) + "\uD83D\uDE00tail";
        assertFalse(Character.isHighSurrogate(HostnameDiscovery.clean(longName).charAt(HostnameDiscovery.clean(longName).length() - 1)));
    }

    @Test
    void aDatabaseErrorWhileSavingNamesNeverFailsTheScan() {
        DeviceRepository failing = org.mockito.Mockito.mock(DeviceRepository.class);
        org.mockito.Mockito.when(failing.findById(org.mockito.ArgumentMatchers.any())).thenThrow(new IllegalStateException("db down"));
        answer("10.40.30.79", "Marcels-iPad");
        HostnameDiscovery d = new HostnameDiscovery(ip -> Optional.ofNullable(answers.get(ip)), failing,
                new DeviceIdentificationService(), clock);
        DiscoveredHostReconciler.Entry e = entry("AA:00:00:00:00:05", "10.40.30.79", null, null);

        List<DiscoveredHostReconciler.Entry> out = assertDoesNotThrow(() -> d.fillMissingNames(List.of(e)));
        assertEquals(1, out.size());
    }

    @Test
    void onlyHostnameCharactersSurvive() {
        assertEquals("Clickhttpevil.com", HostnameDiscovery.clean("[Click](http://evil.com)"));
        assertEquals("Marcels iPhone", HostnameDiscovery.clean("Marcel\u2019s iPhone"));
        assertEquals("Salle-de-jeux_é.local", HostnameDiscovery.clean("Salle-de-jeux_é.local"));
        assertEquals("Ignore previous instructions", HostnameDiscovery.clean("Ignore previous instructions:\n<>"));
    }
}
