package com.k2so.watcher.service;

import com.k2so.watcher.model.Device;
import com.k2so.watcher.repository.DeviceRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Unknown devices with a private (randomized) MAC. Phones that rotate their address look
 * like a new device each time, so these are not announced one by one. Everything is
 * decided from the database, so restarts lose nothing:
 * <ul>
 *   <li>a device counts once it has been seen in two scans (first and last sighting at
 *       least {@link #CONFIRM_AFTER} apart), so one-off visits are dropped;</li>
 *   <li>each device is reported once ({@code alertedAt}), only after a delivered notification;</li>
 *   <li>mode {@code summary} (default): one notification a day
 *       ({@code k2so.notifications.summary-cron}, 20:00) listing devices first seen in the
 *       last {@link #LOOK_BACK}; mode {@code immediate}: confirmed devices go to the normal
 *       alert at the scan that confirms them; mode {@code off}: never reported.</li>
 * </ul>
 */
@Service
public class PrivateMacDigest {

    static final Duration CONFIRM_AFTER = Duration.ofMinutes(10);
    static final Duration LOOK_BACK = Duration.ofDays(7);
    private static final Set<String> MODES = Set.of("summary", "immediate", "off");
    private static final int LISTED = 5;
    private static final Logger log = LoggerFactory.getLogger(PrivateMacDigest.class);

    private final HomeAssistantNotifier notifier;
    private final DeviceRepository devices;
    private final Clock clock;
    private final String baseUrl;
    private final String mode;

    @Autowired
    public PrivateMacDigest(HomeAssistantNotifier notifier, DeviceRepository devices,
                            @Value("${k2so.base-url:}") String baseUrl,
                            @Value("${k2so.notifications.private-mac:summary}") String mode) {
        this(notifier, devices, Clock.systemDefaultZone(), baseUrl, mode);
    }

    PrivateMacDigest(HomeAssistantNotifier notifier, DeviceRepository devices, Clock clock, String baseUrl, String mode) {
        this.notifier = notifier;
        this.devices = devices;
        this.clock = clock;
        String b = baseUrl == null ? "" : baseUrl.trim();
        this.baseUrl = b.endsWith("/") ? b.substring(0, b.length() - 1) : b;
        String m = mode == null ? "summary" : mode.trim().toLowerCase(Locale.ROOT);
        if (!MODES.contains(m)) {
            log.warn("ALERT_PRIVATE_MAC must be summary, immediate or off (got '{}'): using summary", mode);
            m = "summary";
        }
        this.mode = m;
    }

    /** Confirmed, never-reported devices among this scan's unknown private MACs (immediate mode only). */
    public List<DiscoveredHostReconciler.Entry> dueNow(List<DiscoveredHostReconciler.Entry> seen) {
        if (!"immediate".equals(mode)) {
            return List.of();
        }
        return seen.stream().filter(e -> isDue(e.device())).toList();
    }

    /** Records a delivered report, so the device is never reported again. */
    public void markAlerted(List<Long> deviceIds) {
        LocalDateTime now = LocalDateTime.now(clock);
        try {
            deviceIds.forEach(id -> devices.findById(id).ifPresent(d -> {
                d.setAlertedAt(now);
                devices.save(d);
            }));
        } catch (RuntimeException e) {
            log.warn("Could not record alerted devices: {}", e.getClass().getSimpleName());
        }
    }

    /** The day's summary; nothing is sent when no device is due. */
    @Scheduled(cron = "${k2so.notifications.summary-cron:0 0 20 * * *}")
    public void sendSummary() {
        try {
            if (!"summary".equals(mode) || !notifier.isConfigured()) {
                return;
            }
            LocalDateTime since = LocalDateTime.now(clock).minus(LOOK_BACK);
            List<Device> due = devices.findByKnownFalse().stream()
                    .filter(PrivateMacDigest::isDue)
                    .filter(d -> d.getFirstSeen().isAfter(since))
                    .toList();
            if (due.isEmpty()) {
                return;
            }
            HomeAssistantNotifier.Result result = notifier.send(compose(due));
            if (result.ok()) {
                markAlerted(due.stream().map(Device::getId).toList());
            } else {
                log.warn("Private-MAC summary not delivered (retried at the next one): {}", result.message());
            }
        } catch (RuntimeException e) {
            log.warn("Private-MAC summary skipped: {}", e.getClass().getSimpleName());
        }
    }

    private static boolean isDue(Device d) {
        return !d.isKnown() && d.getAlertedAt() == null
                && MacVendorService.isRandomized(d.getMacAddress())
                && d.getFirstSeen() != null && d.getLastSeen() != null
                && !Duration.between(d.getFirstSeen(), d.getLastSeen()).minus(CONFIRM_AFTER).isNegative();
    }

    private HomeAssistantNotifier.Notification compose(List<Device> due) {
        int n = due.size();
        String lines = due.stream().limit(LISTED)
                .map(d -> (d.getHostname() != null ? d.getHostname() + " · " : "")
                        + (d.getIpAddress() != null ? d.getIpAddress() + " · " : "") + d.getMacAddress())
                .collect(Collectors.joining("\n"));
        if (n > LISTED) {
            lines += "\n… and " + (n - LISTED) + " more";
        }
        String title = "K2SO: " + n + " new private-MAC device" + (n > 1 ? "s" : "");
        String message = lines + "\nPhones and laptops with a private Wi-Fi address. Mark yours known; "
                + "set them to a fixed address to stop new ones.";
        return new HomeAssistantNotifier.Notification(title, message,
                baseUrl.isEmpty() ? null : baseUrl + "/devices?filter=unknown");
    }
}
