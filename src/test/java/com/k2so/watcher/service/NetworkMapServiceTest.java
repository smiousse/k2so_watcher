package com.k2so.watcher.service;

import com.k2so.watcher.dto.NetworkMapView;
import com.k2so.watcher.model.Device;
import com.k2so.watcher.model.DeviceRole;
import com.k2so.watcher.model.DeviceType;
import com.k2so.watcher.model.LinkType;
import com.k2so.watcher.repository.AppSettingsRepository;
import com.k2so.watcher.repository.DeviceRepository;
import com.k2so.watcher.util.VlanResolver;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.autoconfigure.orm.jpa.TestEntityManager;

import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

@DataJpaTest
class NetworkMapServiceTest {

    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 5, 12, 0);

    @Autowired
    private DeviceRepository devices;
    @Autowired
    private AppSettingsRepository settingsRepository;
    @Autowired
    private TestEntityManager em;

    private NetworkMapService service;
    private AppSettingsService settings;
    private Device router;
    private Device kitchen;
    private Device iotAp;
    private Device sw;

    @BeforeEach
    void setUp() {
        settings = new AppSettingsService(settingsRepository);
        service = new NetworkMapService(devices, new VlanResolver("LAN:1:10.40.30.0/25,IoT:50:10.40.30.128/25"), settings);
        router = device("30:DE:4B:00:00:01", "10.40.30.130", DeviceType.ROUTER, DeviceRole.ROUTER, null);
        sw = device("8C:90:2D:00:00:03", "10.40.30.132", DeviceType.SWITCH, null, router);
        // a second-level access point on the IoT VLAN must not become the IoT default
        device("94:83:C4:00:00:09", "10.40.30.226", DeviceType.ACCESS_POINT, DeviceRole.ACCESS_POINT, sw);
        kitchen = device("68:4A:76:00:00:02", "10.40.30.3", DeviceType.ACCESS_POINT, DeviceRole.ACCESS_POINT, router);
        iotAp = device("C0:36:53:00:00:04", "10.40.30.135", DeviceType.ROUTER, DeviceRole.ACCESS_POINT, router);
    }

    private Device device(String mac, String ip, DeviceType type, DeviceRole role, Device parent) {
        Device d = new Device();
        d.setMacAddress(mac);
        d.setIpAddress(ip);
        d.setDeviceType(type);
        d.setRole(role);
        d.setOnline(true);
        d.setKnown(true);
        if (parent != null) {
            d.setParentId(parent.getId());
        }
        d = em.persistAndFlush(d);
        d.setLastSeen(NOW.minusHours(1));
        return em.persistAndFlush(d);
    }

    private NetworkMapView.Node node(NetworkMapView map, Device d) {
        return map.nodes().stream().filter(n -> n.id() == d.getId()).findFirst().orElseThrow();
    }

    @Test
    void wifiDeviceWithoutParentGoesToTheDefaultAccessPointOfItsVlan() {
        Device phone = device("5E:BA:A8:00:00:06", "10.40.30.54", DeviceType.SMARTPHONE, null, null);
        Device sensor = device("E8:DB:84:00:00:07", "10.40.30.165", DeviceType.TEMPERATURE_SENSOR, null, null);

        NetworkMapView map = service.buildMap(NOW);

        NetworkMapView.Node p = node(map, phone);
        assertEquals(kitchen.getId(), p.parentId());
        assertTrue(p.parentInferred());
        assertEquals("WIRELESS", p.link());
        assertEquals("LAN", p.vlan());
        NetworkMapView.Node s = node(map, sensor);
        assertEquals(iotAp.getId(), s.parentId());
        assertEquals("IoT", s.vlan());
    }

    @Test
    void explicitParentAndLinkWin() {
        Device vm = device("BC:24:11:00:00:05", "10.40.30.133", DeviceType.SERVER, null, sw);
        vm.setLinkType(LinkType.VIRTUAL);
        em.persistAndFlush(vm);

        NetworkMapView.Node n = node(service.buildMap(NOW), vm);
        assertEquals(sw.getId(), n.parentId());
        assertFalse(n.parentInferred());
        assertEquals("VIRTUAL", n.link());
        assertEquals("SERVER", n.role());
    }

    @Test
    void infrastructureWithoutParentHangsOffTheRouterWired() {
        Device ap = device("AA:00:00:00:00:10", "10.40.30.10", DeviceType.ACCESS_POINT, null, null);

        NetworkMapView.Node n = node(service.buildMap(NOW), ap);
        assertEquals(router.getId(), n.parentId());
        assertTrue(n.parentInferred());
        assertEquals("WIRED", n.link());
        assertEquals("ACCESS_POINT", n.role());
    }

    @Test
    void routerHasNoParent() {
        NetworkMapView.Node n = node(service.buildMap(NOW), router);
        assertNull(n.parentId());
        assertEquals("ROUTER", n.role());
    }

    @Test
    void deviceWithoutIpOrWithMissingParentFallsBackToInference() {
        Device noIp = device("AA:00:00:00:00:11", null, DeviceType.UNKNOWN, null, null);
        Device orphan = device("AA:00:00:00:00:12", "10.40.30.60", DeviceType.UNKNOWN, null, null);
        orphan.setParentId(999_999L);
        em.persistAndFlush(orphan);

        NetworkMapView map = service.buildMap(NOW);
        assertEquals(router.getId(), node(map, noIp).parentId());
        assertNull(node(map, noIp).vlan());
        assertEquals(kitchen.getId(), node(map, orphan).parentId());
        assertTrue(node(map, orphan).parentInferred());
    }

    @Test
    void flagsUnknownAndStaleDevices() {
        Device stranger = device("2A:7A:35:00:00:13", "10.40.30.57", DeviceType.UNKNOWN, null, null);
        stranger.setKnown(false);
        Device old = device("78:1C:3C:00:00:14", "10.40.30.212", DeviceType.GARAGE_DOOR, null, null);
        old.setOnline(false);
        old.setLastSeen(NOW.minusDays(20));
        Device asleep = device("62:1F:4A:00:00:15", "10.40.30.52", DeviceType.TABLET, null, null);
        asleep.setOnline(false);
        asleep.setLastSeen(NOW.minusDays(2));
        em.persistAndFlush(stranger);
        em.persistAndFlush(old);
        em.persistAndFlush(asleep);

        NetworkMapView map = service.buildMap(NOW);
        assertFalse(node(map, stranger).known());
        assertTrue(node(map, old).stale());
        assertFalse(node(map, asleep).stale());
        assertEquals(1, map.summary().unknownOnline());
    }

    @Test
    void describesVlansAndTheWireGuardEntryPoint() {
        settings.createOrUpdateSetting(InventoryImportService.WIREGUARD_NAME, "WireGuard (vpn.example.net)", "");
        settings.createOrUpdateSetting(InventoryImportService.WIREGUARD_PEERS, "10.10.10.2,10.10.10.3", "");

        NetworkMapView map = service.buildMap(NOW);
        assertEquals(List.of("LAN", "IoT"), map.vlans().stream().map(NetworkMapView.Vlan::name).toList());
        assertEquals("WireGuard (vpn.example.net)", map.vpn().name());
        assertEquals(List.of("10.10.10.2", "10.10.10.3"), map.vpn().peers());
    }

    @Test
    void noWireGuardWhenNotConfigured() {
        assertNull(service.buildMap(NOW).vpn());
    }

    @Test
    void routerNeverGetsAParentEvenWhenOneIsStored() {
        router.setParentId(sw.getId());
        em.persistAndFlush(router);

        NetworkMapView map = service.buildMap(NOW);
        assertNull(node(map, router).parentId());
        assertEquals(router.getId(), node(map, sw).parentId());
    }

    @Test
    void storedParentCycleFallsBackToInference() {
        Device a = device("AA:00:00:00:00:21", "10.40.30.21", DeviceType.SERVER, null, null);
        Device b = device("AA:00:00:00:00:22", "10.40.30.22", DeviceType.SERVER, null, a);
        a.setParentId(b.getId());
        em.persistAndFlush(a);

        NetworkMapView map = service.buildMap(NOW);
        // one of them keeps its stored parent, the loop is broken at the other
        long reachingRouter = map.nodes().stream()
                .filter(n -> n.id() == a.getId() || n.id() == b.getId())
                .filter(n -> n.parentId() != null && n.parentId().equals(router.getId()))
                .count();
        assertEquals(1, reachingRouter);
    }

    @Test
    void secondRouterHangsOffTheMainOne() {
        Device modem = device("AA:00:00:00:00:23", "10.40.30.2", DeviceType.ROUTER, null, null);

        NetworkMapView.Node n = node(service.buildMap(NOW), modem);
        assertEquals(router.getId(), n.parentId());
        assertEquals("WIRED", n.link());
    }

    @Test
    void serverWithoutParentIsWiredToTheRouter() {
        Device nas = device("AA:00:00:00:00:24", "10.40.30.24", DeviceType.NAS, null, null);

        NetworkMapView.Node n = node(service.buildMap(NOW), nas);
        assertEquals(router.getId(), n.parentId());
        assertEquals("WIRED", n.link());
    }
}
