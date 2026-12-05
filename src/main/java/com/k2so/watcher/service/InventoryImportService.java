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
    private final ObjectMapper objectMapper = new ObjectMapper();

    public InventoryImportService(DeviceRepository deviceRepository, AppSettingsService settings) {
        this.deviceRepository = deviceRepository;
        this.settings = settings;
    }

    public record Result(int updated, List<String> missingMacs) {
    }

    private record Entry(String key, JsonNode node, boolean infrastructure) {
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
