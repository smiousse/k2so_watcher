package com.k2so.watcher.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.k2so.watcher.model.Device;
import com.k2so.watcher.model.DeviceRole;
import com.k2so.watcher.model.DeviceType;
import com.k2so.watcher.model.LinkType;
import com.k2so.watcher.repository.DeviceRepository;
import com.k2so.watcher.util.NetworkUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.*;

/**
 * Imports names, types, roles and parents from a hand-made network inventory
 * (data/network_inventory.json), matched by MAC. Devices not in the database are reported,
 * never created: a MAC is only recorded once a scan has seen it.
 *
 * <p>Inventory shape: {@code infrastructure[]} (id, name, ip, mac, role, parent, link),
 * {@code devices[]} (optional id, name, ip, mac, type, parent, link) and {@code stale[]}
 * (name, mac). {@code parent} names another entry's {@code id}; a trailing {@code ?} or a
 * {@code ?} link means "not sure" and is left for the map to infer.
 */
@Service
public class InventoryImportService {

    public static final String IMPORTED_AT = "inventory.imported-at";
    public static final String WIREGUARD_NAME = "network.wireguard.name";
    public static final String WIREGUARD_PEERS = "network.wireguard.peers";

    private static final Logger log = LoggerFactory.getLogger(InventoryImportService.class);

    private static final Map<String, DeviceType> TYPES = Map.ofEntries(
            Map.entry("PHONE", DeviceType.SMARTPHONE), Map.entry("TABLET", DeviceType.TABLET),
            Map.entry("COMPUTER", DeviceType.COMPUTER), Map.entry("LAPTOP", DeviceType.LAPTOP),
            Map.entry("CONSOLE", DeviceType.GAMING_CONSOLE), Map.entry("PRINTER", DeviceType.PRINTER),
            Map.entry("PRINTER_3D", DeviceType.PRINTER), Map.entry("TV", DeviceType.SMART_TV),
            Map.entry("STREAMING", DeviceType.STREAMING_DEVICE), Map.entry("SMART_DISPLAY", DeviceType.SMART_DISPLAY),
            Map.entry("SPEAKER", DeviceType.SMART_SPEAKER), Map.entry("CAMERA", DeviceType.CAMERA),
            Map.entry("CAMERA_HUB", DeviceType.CAMERA), Map.entry("PLUG", DeviceType.SMART_PLUG),
            Map.entry("SWITCH_LIGHT", DeviceType.SMART_SWITCH), Map.entry("SENSOR", DeviceType.TEMPERATURE_SENSOR),
            Map.entry("SMART_HOME", DeviceType.SMART_HOME), Map.entry("APPLIANCE", DeviceType.APPLIANCE),
            Map.entry("GARAGE_DOOR", DeviceType.GARAGE_DOOR), Map.entry("EV_CHARGER", DeviceType.EV_CHARGER),
            Map.entry("SERVER", DeviceType.SERVER), Map.entry("NAS", DeviceType.NAS),
            Map.entry("ROUTER", DeviceType.ROUTER), Map.entry("ACCESS_POINT", DeviceType.ACCESS_POINT),
            Map.entry("SWITCH", DeviceType.SWITCH));

    private static final Map<String, LinkType> LINKS = Map.of(
            "wired", LinkType.WIRED, "wireless", LinkType.WIRELESS, "virtual", LinkType.VIRTUAL);

    private final DeviceRepository deviceRepository;
    private final AppSettingsService settings;
    private final Path inventoryFile;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public InventoryImportService(DeviceRepository deviceRepository, AppSettingsService settings) {
        this(deviceRepository, settings, "./data/network_inventory.json");
    }

    @Autowired
    public InventoryImportService(DeviceRepository deviceRepository, AppSettingsService settings,
                                  @Value(
                                          "${k2so.inventory.path:./data/network_inventory.json}") String inventoryFile) {
        this.deviceRepository = deviceRepository;
        this.settings = settings;
        this.inventoryFile = Path.of(inventoryFile);
    }

    public Path inventoryFile() {
        return inventoryFile;
    }

    public static final String CLAIMED = "inventory.claimed-macs";

    public record Result(int updated, List<String> missingMacs) {
    }

    private record Entry(String key, JsonNode node, boolean infrastructure) {
    }

    /**
     * Gives a device seen for the first time its inventory name, type and parent and marks
     * it known, when its MAC is listed in the inventory file (pre-identified devices, e.g. a
     * phone's fixed private MAC). Does not save. False when unlisted, no file, or any error:
     * this never breaks a scan.
     */
    public boolean applyListed(Device device) {
        try {
            return applyListed(device, loadListing());
        } catch (RuntimeException e) {
            log.warn("Inventory lookup skipped: {}", e.getMessage());
            return false;
        }
    }

    private boolean applyListed(Device device, List<Entry> entries) {
        if (device.getMacAddress() == null || entries.isEmpty()) {
            return false;
        }
        String mac = NetworkUtils.normalizeMacAddress(device.getMacAddress());
        Optional<Entry> listed = entries.stream()
                .filter(e -> mac.equals(NetworkUtils.normalizeMacAddress(text(e.node(), "mac"))))
                .findFirst();
        if (listed.isEmpty()) {
            return false;
        }
        Map<String, Device> byKey = new HashMap<>();
        String parent = text(listed.get().node(), "parent");
        entries.stream().filter(e -> e.key() != null && e.key().equals(parent))
                .map(e -> text(e.node(), "mac")).filter(Objects::nonNull).findFirst()
                .flatMap(m -> deviceRepository.findByMacAddress(NetworkUtils.normalizeMacAddress(m)))
                .ifPresent(p -> byKey.put(parent, p));
        apply(listed.get(), device, byKey);
        log.info("Device {} recognised from the inventory (type {})", mac, device.getDeviceType());
        return true;
    }

    /** Inventory entries from the file, or none when there is no readable file. */
    private List<Entry> loadListing() {
        if (!Files.isReadable(inventoryFile)) {
            return List.of();
        }
        try {
            return parseEntries(Files.readString(inventoryFile));
        } catch (IOException e) {
            throw new IllegalArgumentException("cannot read " + inventoryFile, e);
        }
    }

    /**
     * Claims devices already in the database that are listed in the inventory but were
     * missing when it was imported. Only devices nobody touched (not known, no name, no
     * hand-set topology or notes), and each MAC once: a device the user un-marks stays so.
     * Runs at each start and daily, so inventory edits apply without a restart.
     */
    @Transactional
    public int applyToUnclaimed() {
        List<Entry> entries;
        try {
            entries = loadListing();
        } catch (RuntimeException e) {
            log.warn("Inventory claim skipped: {}", e.getMessage());
            return 0;
        }
        if (entries.isEmpty()) {
            return 0;
        }
        Set<String> claimed = new LinkedHashSet<>(Arrays.asList(
                settings.getSettingValue(CLAIMED, "").split(",")));
        claimed.remove("");
        int count = 0;
        for (Device d : deviceRepository.findByKnownFalse()) {
            String mac = NetworkUtils.normalizeMacAddress(d.getMacAddress());
            if (claimed.contains(mac) || PlaceholderDeviceCleanup.hasUserData(d) || !applyListed(d, entries)) {
                continue;
            }
            deviceRepository.save(d);
            claimed.add(mac);
            count++;
        }
        if (count > 0) {
            settings.createOrUpdateSetting(CLAIMED, String.join(",", claimed),
                    "Devices recognised from the inventory after the import (each MAC once)");
            log.info("Recognised {} devices from the inventory", count);
        }
        return count;
    }

    /**
     * Imports the file unless an import already ran. A missing or broken file imports
     * nothing and is retried at the next start.
     */
    @Transactional
    public Optional<Result> importOnce(Path file) {
        if (!settings.getSettingValue(IMPORTED_AT, "").isBlank() || !Files.isReadable(file)) {
            return Optional.empty();
        }
        try {
            Result result = importJson(Files.readString(file));
            settings.createOrUpdateSetting(IMPORTED_AT, LocalDateTime.now().toString(),
                    "When the network inventory was imported; clear it to import again at the next start");
            log.info("Imported network inventory {}: {} devices updated, {} not in the database {}",
                    file, result.updated(), result.missingMacs().size(), result.missingMacs());
            return Optional.of(result);
        } catch (IOException | IllegalArgumentException e) {
            log.error("Could not import network inventory {}: {}", file, e.getMessage());
            return Optional.empty();
        }
    }

    @Transactional
    public Result importJson(String json) {
        List<Entry> entries = parseEntries(json);

        Map<String, Device> byKey = new HashMap<>();
        Map<Entry, Device> matched = new LinkedHashMap<>();
        List<String> missing = new ArrayList<>();
        for (Entry e : entries) {
            String mac = text(e.node(), "mac");
            if (mac == null) {
                if ("VPN".equals(text(e.node(), "role"))) {
                    storeVpn(e.node());
                }
                continue;
            }
            String normalized = NetworkUtils.normalizeMacAddress(mac);
            Optional<Device> device = deviceRepository.findByMacAddress(normalized);
            if (device.isEmpty()) {
                missing.add(normalized);
                continue;
            }
            matched.put(e, device.get());
            if (e.key() != null) {
                byKey.put(e.key(), device.get());
            }
        }

        matched.forEach((e, device) -> apply(e, device, byKey));
        deviceRepository.saveAll(matched.values());
        return new Result(matched.size(), List.copyOf(missing));
    }

    private void apply(Entry e, Device device, Map<String, Device> byKey) {
        JsonNode n = e.node();
        String name = text(n, "name");
        if (name != null) {
            device.setCustomName(name);
        }
        device.setKnown(true);
        String type = text(n, e.infrastructure() ? "role" : "type");
        DeviceType deviceType = type == null ? null : TYPES.get(type);
        if (deviceType != null) {
            device.setDeviceType(deviceType);
            device.setRole(null); // follows the type
        }
        String parent = text(n, "parent");
        Device parentDevice = parent == null || parent.endsWith("?") ? null : byKey.get(parent);
        if (parentDevice != null && parentDevice != device && !leadsTo(parentDevice, device, byKey)) {
            device.setParentId(parentDevice.getId());
        } else if (parentDevice != null) {
            log.warn("Inventory parent '{}' of {} would make a loop: left for the map to infer", parent, device.getMacAddress());
        }
        String link = text(n, "link");
        if (link != null && LINKS.containsKey(link)) {
            device.setLinkType(LINKS.get(link));
        }
    }

    private List<Entry> parseEntries(String json) {
        JsonNode root;
        try {
            root = objectMapper.readTree(json);
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("Inventory is not valid JSON: " + e.getOriginalMessage(), e);
        }
        List<Entry> entries = new ArrayList<>();
        root.path("infrastructure").forEach(n -> entries.add(new Entry(text(n, "id"), n, true)));
        root.path("devices").forEach(n -> entries.add(new Entry(text(n, "id"), n, false)));
        root.path("stale").forEach(n -> entries.add(new Entry(null, n, false)));
        return entries;
    }

    /** True when following the parents already set from {@code from} reaches {@code target}. */
    private static boolean leadsTo(Device from, Device target, Map<String, Device> byKey) {
        Map<Long, Device> byId = new HashMap<>();
        byKey.values().forEach(d -> byId.put(d.getId(), d));
        Set<Long> seen = new HashSet<>();
        Device cur = from;
        while (cur != null && seen.add(cur.getId())) {
            if (cur.getId().equals(target.getId())) {
                return true;
            }
            cur = cur.getParentId() == null ? null : byId.get(cur.getParentId());
        }
        return false;
    }

    private void storeVpn(JsonNode n) {
        String name = Optional.ofNullable(text(n, "name")).orElse("WireGuard");
        List<String> peers = new ArrayList<>();
        n.path("peers").forEach(p -> peers.add(p.asText()));
        settings.createOrUpdateSetting(WIREGUARD_NAME, name, "VPN entry point shown on the network map");
        settings.createOrUpdateSetting(WIREGUARD_PEERS, String.join(",", peers), "VPN peers shown on the network map");
    }

    private static String text(JsonNode n, String field) {
        JsonNode v = n.get(field);
        if (v == null || v.isNull()) {
            return null;
        }
        String s = v.asText().trim();
        return s.isEmpty() ? null : s;
    }
}
