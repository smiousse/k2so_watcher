package com.k2so.watcher.discovery;

import com.k2so.watcher.model.Device;
import com.k2so.watcher.model.DeviceType;
import com.k2so.watcher.repository.DeviceRepository;
import com.k2so.watcher.service.DeviceIdentificationService;
import com.k2so.watcher.service.DiscoveredHostReconciler;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import jakarta.annotation.PreDestroy;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * After a scan, asks the devices that have no hostname for their own name (mDNS, then
 * NetBIOS), stores it as the hostname and guesses the type from it when the type is still
 * unknown. A custom name or type set by hand is never touched. A device that does not
 * answer is asked again after {@link #RETRY_AFTER}.
 */
@Service
public class HostnameDiscovery {

    static final Duration RETRY_AFTER = Duration.ofHours(6);
    /** The whole batch is bounded: the scan never waits longer than this for names. */
    static final Duration BATCH_LIMIT = Duration.ofSeconds(30);
    /** Devices asked per scan; the rest wait for the next scan (never-asked ones first). */
    static final int MAX_PER_SCAN = 64;
    private static final int MAX_LENGTH = 63;
    private static final Logger log = LoggerFactory.getLogger(HostnameDiscovery.class);

    private final HostnameResolver resolver;
    private final DeviceRepository devices;
    private final DeviceIdentificationService identification;
    private final Clock clock;
    private final ExecutorService pool = Executors.newFixedThreadPool(8, r -> {
        Thread t = new Thread(r, "hostname-probe");
        t.setDaemon(true);
        return t;
    });
    private final Map<String, Instant> lastMiss = new ConcurrentHashMap<>();

    @Autowired
    public HostnameDiscovery(HostnameResolver resolver, DeviceRepository devices,
                             DeviceIdentificationService identification) {
        this(resolver, devices, identification, Clock.systemUTC());
    }

    HostnameDiscovery(HostnameResolver resolver, DeviceRepository devices,
                      DeviceIdentificationService identification, Clock clock) {
        this.resolver = resolver;
        this.devices = devices;
        this.identification = identification;
        this.clock = clock;
    }

    @PreDestroy
    void shutdown() {
        pool.shutdownNow();
    }

    /**
     * Returns the entries, with the hostname filled in where a device told its name.
     * Never throws: any failure leaves the entries as they were.
     */
    public List<DiscoveredHostReconciler.Entry> fillMissingNames(List<DiscoveredHostReconciler.Entry> entries) {
        try {
            return fill(entries);
        } catch (RuntimeException e) {
            log.warn("Device name discovery skipped: {}", e.getClass().getSimpleName());
            return entries;
        }
    }

    private List<DiscoveredHostReconciler.Entry> fill(List<DiscoveredHostReconciler.Entry> entries) {
        Instant now = clock.instant();
        lastMiss.values().removeIf(t -> !now.isBefore(t.plus(RETRY_AFTER)));
        Map<DiscoveredHostReconciler.Entry, Future<Optional<String>>> asks = new LinkedHashMap<>();
        entries.stream()
                .filter(e -> needsName(e))
                .limit(MAX_PER_SCAN)
                .forEach(e -> asks.put(e, pool.submit(() -> resolver.resolve(e.ip()))));
        if (asks.isEmpty()) {
            return entries;
        }
        long deadline = System.nanoTime() + BATCH_LIMIT.toNanos();
        Map<Long, String> found = new HashMap<>();
        asks.forEach((e, future) -> {
            Optional<String> name = await(future, deadline).map(HostnameDiscovery::clean).filter(s -> !s.isEmpty());
            if (name.isPresent()) {
                found.put(e.device().getId(), name.get());
                lastMiss.remove(e.device().getMacAddress());
            } else {
                lastMiss.put(e.device().getMacAddress(), now);
            }
        });
        found.forEach(this::store);
        if (!found.isEmpty()) {
            log.info("Learned {} device names: {}", found.size(), found.values());
        }
        return entries.stream().map(e -> {
            String name = found.get(e.device().getId());
            return name == null ? e : new DiscoveredHostReconciler.Entry(e.device(), e.isNew(), e.ip(), name,
                    e.vendor(), e.cameOnline(), e.previousSeen());
        }).toList();
    }

    /** No hostname yet, and not a recent non-answer (misses older than RETRY_AFTER were pruned). */
    private boolean needsName(DiscoveredHostReconciler.Entry e) {
        Device d = e.device();
        if (e.ip() == null || (d.getHostname() != null && !d.getHostname().isBlank())) {
            return false;
        }
        return !lastMiss.containsKey(d.getMacAddress());
    }

    private static Optional<String> await(Future<Optional<String>> future, long deadline) {
        try {
            return future.get(Math.max(0, deadline - System.nanoTime()), TimeUnit.NANOSECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return Optional.empty();
        } catch (ExecutionException | TimeoutException | RuntimeException e) {
            future.cancel(true);
            return Optional.empty();
        }
    }

    /**
     * The name comes from the device and ends up in the UI, Home Assistant notifications
     * (Markdown) and AI prompts: keep hostname characters only (letters, accents, digits,
     * space, dot, dash, underscore), trim, and bound the length.
     */
    static String clean(String raw) {
        String s = raw.replaceAll("[^\\p{L}\\p{M}\\p{N} ._-]", "").replaceAll(" {2,}", " ").strip();
        if (s.length() <= MAX_LENGTH) {
            return s;
        }
        int end = Character.isHighSurrogate(s.charAt(MAX_LENGTH - 1)) ? MAX_LENGTH - 1 : MAX_LENGTH;
        return s.substring(0, end);
    }

    private void store(Long id, String name) {
        try {
            devices.findById(id).ifPresent(d -> {
                d.setHostname(name);
                if (d.getDeviceType() == null || d.getDeviceType() == DeviceType.UNKNOWN) {
                    d.setDeviceType(identification.identifyDeviceType(d));
                }
                devices.save(d);
            });
        } catch (RuntimeException e) {
            log.warn("Could not store the name of device {}: {}", id, e.getClass().getSimpleName());
        }
    }
}
