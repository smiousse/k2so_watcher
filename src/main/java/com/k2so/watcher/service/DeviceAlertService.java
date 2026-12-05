package com.k2so.watcher.service;

import com.k2so.watcher.model.Device;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.stream.Collectors;

/**
 * Tells Home Assistant when a scan finds a device for the first time, or when a device
 * never marked known comes back online after being away at least {@link #AWAY_FOR}
 * (a device that only missed one scan stays quiet). One notification per scan; the same
 * device at most once every {@link #QUIET_PERIOD}, counted from a delivered alert, so a
 * failed send is retried at the next scan. When many devices come back at once (a scan
 * that missed a VLAN), one summary replaces the list. Sending happens off the scan
 * thread and a failure never affects the scan.
 */
@Service
public class DeviceAlertService {

    static final Duration QUIET_PERIOD = Duration.ofHours(12);
    static final Duration AWAY_FOR = Duration.ofHours(1);
    private static final int LISTED = 5;
    private static final int OUTAGE = 10;
    private static final Logger log = LoggerFactory.getLogger(DeviceAlertService.class);

    private final HomeAssistantNotifier notifier;
    private final Executor executor;
    private final Clock clock;
    private final String baseUrl;
    private final Map<String, Instant> lastAlert = new ConcurrentHashMap<>();

    @Autowired
    public DeviceAlertService(HomeAssistantNotifier notifier,
                              @Value("${k2so.base-url:}") String baseUrl) {
        this(notifier, Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "device-alerts");
            t.setDaemon(true);
            return t;
        }), Clock.systemDefaultZone(), baseUrl);
    }

    DeviceAlertService(HomeAssistantNotifier notifier, Executor executor, Clock clock, String baseUrl) {
        this.notifier = notifier;
        this.executor = executor;
        this.clock = clock;
        String b = baseUrl == null ? "" : baseUrl.trim();
        this.baseUrl = b.endsWith("/") ? b.substring(0, b.length() - 1) : b;
    }

    /** Called after each scan; scans run one at a time, synchronized keeps that safe anyway. */
    public synchronized void onScan(List<DiscoveredHostReconciler.Entry> entries) {
        try {
            if (!notifier.isConfigured()) {
                return;
            }
            Instant now = clock.instant();
            lastAlert.values().removeIf(t -> !now.isBefore(t.plus(QUIET_PERIOD)));
            LocalDateTime awaySince = LocalDateTime.now(clock).minus(AWAY_FOR);
            List<DiscoveredHostReconciler.Entry> alerts = entries.stream()
                    .filter(e -> e.isNew() || (e.cameOnline() && !e.device().isKnown()
                            && (e.previousSeen() == null || e.previousSeen().isBefore(awaySince))))
                    .filter(e -> !lastAlert.containsKey(e.device().getMacAddress()))
                    .toList();
            if (alerts.isEmpty()) {
                return;
            }
            HomeAssistantNotifier.Notification notification = compose(alerts);
            List<String> macs = alerts.stream().map(e -> e.device().getMacAddress()).toList();
            executor.execute(() -> send(notification, macs, now));
        } catch (RuntimeException e) {
            log.warn("Device alert skipped: {}", e.getClass().getSimpleName());
        }
    }

    private void send(HomeAssistantNotifier.Notification notification, List<String> macs, Instant at) {
        try {
            HomeAssistantNotifier.Result result = notifier.send(notification);
            if (result.ok()) {
                macs.forEach(mac -> lastAlert.put(mac, at));
            } else {
                log.warn("Device alert not delivered (retried next scan): {}", result.message());
            }
        } catch (RuntimeException e) {
            log.warn("Device alert not delivered (retried next scan): {}", e.getClass().getSimpleName());
        }
    }

    HomeAssistantNotifier.Notification compose(List<DiscoveredHostReconciler.Entry> alerts) {
        long back = alerts.stream().filter(e -> !e.isNew()).count();
        if (back > OUTAGE) {
            long fresh = alerts.size() - back;
            return new HomeAssistantNotifier.Notification("K2SO: " + back + " devices back online",
                    "Unknown devices came back together: an earlier scan probably missed part of the network."
                            + (fresh > 0 ? " Also " + fresh + " new device" + (fresh > 1 ? "s" : "") + "." : ""),
                    link("/devices?filter=unknown"));
        }
        if (alerts.size() == 1) {
            DiscoveredHostReconciler.Entry e = alerts.get(0);
            String title = e.isNew() ? "K2SO: New device on the network" : "K2SO: Unknown device online";
            return new HomeAssistantNotifier.Notification(title, describe(e), link("/devices/" + e.device().getId()));
        }
        String lines = alerts.stream().limit(LISTED).map(DeviceAlertService::describe)
                .collect(Collectors.joining("\n"));
        if (alerts.size() > LISTED) {
            lines += "\n… and " + (alerts.size() - LISTED) + " more";
        }
        return new HomeAssistantNotifier.Notification("K2SO: " + alerts.size() + " new or unknown devices online",
                lines, link("/devices?filter=unknown"));
    }

    private static String describe(DiscoveredHostReconciler.Entry e) {
        Device d = e.device();
        StringBuilder s = new StringBuilder();
        String name = d.getCustomName() != null && !d.getCustomName().isBlank() ? d.getCustomName() : e.hostname();
        if (name != null && !name.isBlank()) {
            s.append(name).append(" · ");
        }
        s.append(e.ip()).append(" · ").append(d.getMacAddress());
        if (e.vendor() != null && !e.vendor().isBlank() && !"Unknown".equals(e.vendor())) {
            s.append(" (").append(e.vendor()).append(')');
        }
        return s.toString();
    }

    private String link(String path) {
        return baseUrl.isEmpty() ? null : baseUrl + path;
    }
}
