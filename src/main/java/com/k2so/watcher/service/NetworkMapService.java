package com.k2so.watcher.service;

import com.k2so.watcher.dto.NetworkMapView;
import com.k2so.watcher.model.Device;
import com.k2so.watcher.model.DeviceRole;
import com.k2so.watcher.model.DeviceType;
import com.k2so.watcher.model.LinkType;
import com.k2so.watcher.repository.DeviceRepository;
import com.k2so.watcher.util.VlanResolver;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Builds the network map: every device with its VLAN (from its IP) and its parent.
 * A parent set on the device (inventory import or device page) wins; otherwise it is
 * inferred: the router has none, access points and switches hang off the router, and
 * every other device goes to the default access point of its VLAN: the access point
 * plugged straight into the router with an IP in that VLAN (Wi-Fi is the common case).
 */
@Service
public class NetworkMapService {

    /** Offline for longer than this: shown as "not seen lately". */
    static final Duration STALE_AFTER = Duration.ofDays(7);

    private final DeviceRepository deviceRepository;
    private final VlanResolver vlans;
    private final AppSettingsService settings;

    public NetworkMapService(DeviceRepository deviceRepository, VlanResolver vlans, AppSettingsService settings) {
        this.deviceRepository = deviceRepository;
        this.vlans = vlans;
        this.settings = settings;
    }

    @Transactional(readOnly = true)
    public NetworkMapView buildMap() {
        return buildMap(LocalDateTime.now());
    }

    @Transactional(readOnly = true)
    public NetworkMapView buildMap(LocalDateTime now) {
        List<Device> all = deviceRepository.findAll();
        Topology topology = new Topology(all);
        List<NetworkMapView.Node> nodes = all.stream()
                .sorted(Comparator.comparing(Device::getId))
                .map(d -> node(d, topology, now))
                .toList();
        int online = (int) nodes.stream().filter(NetworkMapView.Node::online).count();
        int unknownOnline = (int) nodes.stream().filter(n -> n.online() && !n.known()).count();
        List<NetworkMapView.Vlan> vlanViews = vlans.all().stream()
                .map(v -> new NetworkMapView.Vlan(v.name(), v.id(), v.cidr())).toList();
        return new NetworkMapView(nodes, vlanViews, vpn(), new NetworkMapView.Summary(online, nodes.size(), unknownOnline));
    }

    /** Name of the parent the map would give this device if none were set on it. */
    @Transactional(readOnly = true)
    public Optional<String> autoParentName(long deviceId) {
        List<Device> all = deviceRepository.findAll();
        Topology topology = new Topology(all);
        return all.stream().filter(d -> d.getId() == deviceId).findFirst()
                .flatMap(topology::inferredParent)
                .map(Device::getDisplayName);
    }

    private NetworkMapView.Node node(Device d, Topology topology, LocalDateTime now) {
        Optional<Device> explicit = topology.usableParent(d);
        Optional<Device> parent = explicit.isPresent() ? explicit : topology.inferredParent(d);
        LinkType link = d.getLinkType() != null ? d.getLinkType() : parent.map(p -> inferLink(d, p)).orElse(null);
        boolean stale = !d.isOnline() && (d.getLastSeen() == null
                || d.getLastSeen().isBefore(now.minus(STALE_AFTER)));
        DeviceType type = d.getDeviceType() != null ? d.getDeviceType() : DeviceType.UNKNOWN;
        return new NetworkMapView.Node(d.getId(), d.getDisplayName(), d.getIpAddress(), d.getMacAddress(),
                d.getVendor(), type.name(), type.getDisplayName(), d.getRole().name(),
                parent.map(Device::getId).orElse(null), explicit.isEmpty() && parent.isPresent(),
                link == null ? null : link.name(),
                vlans.forIp(d.getIpAddress()).map(VlanResolver.Vlan::name).orElse(null),
                d.isOnline(), d.isKnown(), stale,
                d.getLastSeen() == null ? null : d.getLastSeen().withNano(0).toString());
    }

    private static LinkType inferLink(Device child, Device parent) {
        if (child.getRole().isInfrastructure() || child.getRole() == DeviceRole.SERVER
                || parent.getRole() != DeviceRole.ACCESS_POINT) {
            return LinkType.WIRED;
        }
        return LinkType.WIRELESS;
    }

    private NetworkMapView.Vpn vpn() {
        String name = settings.getSettingValue(InventoryImportService.WIREGUARD_NAME, "");
        if (name.isBlank()) {
            return null;
        }
        String peers = settings.getSettingValue(InventoryImportService.WIREGUARD_PEERS, "");
        return new NetworkMapView.Vpn(name, Arrays.stream(peers.split(","))
                .map(String::trim).filter(s -> !s.isEmpty()).toList());
    }

    /** Index of the devices used to resolve parents. */
    private final class Topology {
        private final Map<Long, Device> byId;
        private final Device router;
        private final Map<String, Device> defaultAccessPoint = new HashMap<>();

        Topology(List<Device> all) {
            byId = all.stream().collect(Collectors.toMap(Device::getId, Function.identity()));
            router = all.stream().filter(d -> d.getRole() == DeviceRole.ROUTER)
                    .min(Comparator.comparing(Device::getId)).orElse(null);
            all.stream()
                    .filter(d -> d.getRole() == DeviceRole.ACCESS_POINT)
                    .filter(d -> router != null && Objects.equals(effectiveParentId(d), router.getId()))
                    .sorted(Comparator.comparing(Device::getId))
                    .forEach(ap -> vlans.forIp(ap.getIpAddress())
                            .ifPresent(v -> defaultAccessPoint.putIfAbsent(v.name(), ap)));
        }

        /** Parent id of an access point, treating "none set" as the router. */
        private Long effectiveParentId(Device d) {
            return usableParent(d).map(Device::getId).orElse(router == null ? null : router.getId());
        }

        private boolean isMainRouter(Device d) {
            return router != null && router.getId().equals(d.getId());
        }

        /** The parent stored on the device, if it exists and is not the device itself. */
        private Optional<Device> storedParent(Device d) {
            if (isMainRouter(d) || d.getParentId() == null || d.getParentId().equals(d.getId())) {
                return Optional.empty();
            }
            return Optional.ofNullable(byId.get(d.getParentId()));
        }

        /**
         * The stored parent, unless following stored parents leads back to this device:
         * such a loop is broken at its member with the highest id, which is then inferred.
         */
        Optional<Device> usableParent(Device d) {
            Optional<Device> parent = storedParent(d);
            Set<Long> loop = new LinkedHashSet<>();
            Optional<Device> cur = parent;
            while (cur.isPresent() && loop.add(cur.get().getId())) {
                if (cur.get().getId().equals(d.getId())) {
                    long highest = loop.stream().mapToLong(Long::longValue).max().orElse(d.getId());
                    return highest == d.getId() ? Optional.empty() : parent;
                }
                cur = storedParent(cur.get());
            }
            return parent;
        }

        Optional<Device> inferredParent(Device d) {
            if (router == null || isMainRouter(d)) {
                return Optional.empty();
            }
            DeviceRole role = d.getRole();
            if (role.isInfrastructure() || role == DeviceRole.SERVER) {
                return Optional.of(router);
            }
            Optional<Device> ap = vlans.forIp(d.getIpAddress()).map(v -> defaultAccessPoint.get(v.name()));
            return Optional.of(ap.filter(a -> !a.getId().equals(d.getId())).orElse(router));
        }
    }
}
