package com.k2so.watcher.service;

import com.k2so.watcher.model.Device;
import com.k2so.watcher.model.DeviceRole;
import com.k2so.watcher.model.DeviceType;
import com.k2so.watcher.model.LinkType;
import com.k2so.watcher.repository.AppSettingsRepository;
import com.k2so.watcher.repository.DeviceRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.autoconfigure.orm.jpa.TestEntityManager;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

@DataJpaTest
class InventoryImportServiceTest {

    private static final String INVENTORY = """
            {
              "infrastructure": [
                {"id": "router", "name": "Omada ER7206", "ip": "10.40.30.1", "mac": "30:DE:4B:00:00:01", "role": "ROUTER"},
                {"id": "eero-kitchen", "name": "eero Kitchen", "ip": "10.40.30.3", "mac": "68:4A:76:00:00:02",
                 "role": "ACCESS_POINT", "parent": "router", "link": "wired"},
                {"id": "switch", "name": "Smart switch", "ip": "10.40.30.132", "mac": "8C:90:2D:00:00:03",
                 "role": "SWITCH", "parent": "router", "link": "wired"},
                {"id": "wireguard", "name": "WireGuard (vpn.example.net)", "role": "VPN", "parent": "router",
                 "peers": ["10.10.10.2", "10.10.10.3"]}
              ],
              "devices": [
                {"id": "proxmox", "ip": "10.40.30.235", "mac": "14:b3:1f:00:00:04", "name": "Proxmox server",
                 "type": "SERVER", "parent": "switch", "link": "wired"},
                {"ip": "10.40.30.133", "mac": "BC:24:11:00:00:05", "name": "Home Assistant (VM)",
                 "type": "SERVER", "parent": "proxmox", "link": "virtual"},
                {"ip": "10.40.30.54", "mac": "5E:BA:A8:00:00:06", "name": "iPhone", "type": "PHONE",
                 "parent": "eero-kitchen?", "link": "?"},
                {"ip": "10.40.30.76", "mac": "3C:FA:06:00:00:07", "name": "Xbox", "type": "CONSOLE",
                 "parent": "?", "link": "?"},
                {"ip": "10.40.30.99", "mac": "AA:BB:CC:00:00:99", "name": "Not in K2SO", "type": "PHONE"}
              ],
              "stale": [
                {"ip": "10.40.30.140", "mac": "8C:4B:14:00:00:08", "name": "Old hub", "last_seen": "2026-11-27"}
              ]
            }
            """;

    @Autowired
    private DeviceRepository devices;
    @Autowired
    private AppSettingsRepository settingsRepository;
    @Autowired
    private TestEntityManager em;
    @TempDir
    Path dir;

    private InventoryImportService importer;
    private AppSettingsService settings;

    @BeforeEach
    void setUp() {
        settings = new AppSettingsService(settingsRepository);
        importer = new InventoryImportService(devices, settings);
        for (String mac : List.of("30:DE:4B:00:00:01", "68:4A:76:00:00:02", "8C:90:2D:00:00:03",
                "14:B3:1F:00:00:04", "BC:24:11:00:00:05", "5E:BA:A8:00:00:06", "3C:FA:06:00:00:07",
                "8C:4B:14:00:00:08")) {
            Device d = new Device();
            d.setMacAddress(mac);
            d.setCustomName("old name");
            d.setDeviceType(DeviceType.UNKNOWN);
            em.persist(d);
        }
        em.flush();
    }

    private Device byMac(String mac) {
        return devices.findByMacAddress(mac).orElseThrow();
    }

    @Test
    void importsNamesTypesRolesAndMarksDevicesKnown() {
        InventoryImportService.Result result = importer.importJson(INVENTORY);

        assertEquals(8, result.updated());
        Device router = byMac("30:DE:4B:00:00:01");
        assertEquals("Omada ER7206", router.getCustomName());
        assertEquals(DeviceType.ROUTER, router.getDeviceType());
        assertEquals(DeviceRole.ROUTER, router.getRole());
        assertNull(router.getStoredRole(), "role follows the type");
        assertTrue(router.isKnown());

        Device eero = byMac("68:4A:76:00:00:02");
        assertEquals(DeviceType.ACCESS_POINT, eero.getDeviceType());
        assertEquals(DeviceRole.ACCESS_POINT, eero.getRole());

        Device xbox = byMac("3C:FA:06:00:00:07");
        assertEquals(DeviceType.GAMING_CONSOLE, xbox.getDeviceType());
        assertEquals(DeviceRole.CLIENT, xbox.getRole());
        assertEquals(DeviceType.SMARTPHONE, byMac("5E:BA:A8:00:00:06").getDeviceType());
        assertEquals(DeviceRole.SERVER, byMac("14:B3:1F:00:00:04").getRole());
        assertEquals("Old hub", byMac("8C:4B:14:00:00:08").getCustomName());
    }

    @Test
    void linksParentsByInventoryKeyAndMacIsCaseInsensitive() {
        importer.importJson(INVENTORY);

        Device router = byMac("30:DE:4B:00:00:01");
        Device sw = byMac("8C:90:2D:00:00:03");
        Device proxmox = byMac("14:B3:1F:00:00:04");
        Device ha = byMac("BC:24:11:00:00:05");
        assertEquals(router.getId(), byMac("68:4A:76:00:00:02").getParentId());
        assertEquals(LinkType.WIRED, byMac("68:4A:76:00:00:02").getLinkType());
        assertEquals(sw.getId(), proxmox.getParentId());
        assertEquals(proxmox.getId(), ha.getParentId());
        assertEquals(LinkType.VIRTUAL, ha.getLinkType());
        assertNull(router.getParentId());
    }

    @Test
    void uncertainParentOrLinkIsLeftForInference() {
        importer.importJson(INVENTORY);

        Device iphone = byMac("5E:BA:A8:00:00:06");
        assertNull(iphone.getParentId());
        assertNull(iphone.getLinkType());
        assertNull(byMac("3C:FA:06:00:00:07").getParentId());
    }

    @Test
    void reportsMacsNotInTheDatabaseAndCreatesNothing() {
        long before = devices.count();
        InventoryImportService.Result result = importer.importJson(INVENTORY);

        assertEquals(List.of("AA:BB:CC:00:00:99"), result.missingMacs());
        assertEquals(before, devices.count());
    }

    @Test
    void storesTheWireGuardEntryPoint() {
        importer.importJson(INVENTORY);

        assertEquals("WireGuard (vpn.example.net)", settings.getSettingValue(InventoryImportService.WIREGUARD_NAME, null));
        assertEquals("10.10.10.2,10.10.10.3", settings.getSettingValue(InventoryImportService.WIREGUARD_PEERS, null));
    }

    @Test
    void importsOnceFromAFile() throws Exception {
        Path file = dir.resolve("network_inventory.json");
        Files.writeString(file, INVENTORY);

        assertTrue(importer.importOnce(file).isPresent());
        Device eero = byMac("68:4A:76:00:00:02");
        eero.setCustomName("renamed by user");
        devices.saveAndFlush(eero);

        assertTrue(importer.importOnce(file).isEmpty());
        assertEquals("renamed by user", byMac("68:4A:76:00:00:02").getCustomName());
    }

    @Test
    void missingFileImportsNothing() {
        assertTrue(importer.importOnce(dir.resolve("absent.json")).isEmpty());
        assertEquals("old name", byMac("68:4A:76:00:00:02").getCustomName());
    }

    @Test
    void rejectsInvalidJson() {
        assertThrows(IllegalArgumentException.class, () -> importer.importJson("{not json"));
    }

    @Test
    void parentCycleInTheInventoryIsNotStored() {
        String looped = """
                {"devices": [
                  {"id": "a", "mac": "14:B3:1F:00:00:04", "name": "A", "type": "SERVER", "parent": "b"},
                  {"id": "b", "mac": "BC:24:11:00:00:05", "name": "B", "type": "SERVER", "parent": "a"}
                ]}
                """;
        importer.importJson(looped);

        Device a = byMac("14:B3:1F:00:00:04");
        Device b = byMac("BC:24:11:00:00:05");
        assertFalse(a.getId().equals(b.getParentId()) && b.getId().equals(a.getParentId()));
    }

    private InventoryImportService withFile() throws Exception {
        Path file = dir.resolve("network_inventory.json");
        Files.writeString(file, INVENTORY);
        return new InventoryImportService(devices, settings, file.toString());
    }

    @Test
    void deviceListedInTheInventoryIsRecognisedWhenItFirstAppears() throws Exception {
        InventoryImportService inventory = withFile();
        inventory.importJson(INVENTORY);
        Device newcomer = new Device();
        newcomer.setMacAddress("AA:BB:CC:00:00:99");

        assertTrue(inventory.applyListed(newcomer));

        assertEquals("Not in K2SO", newcomer.getCustomName());
        assertTrue(newcomer.isKnown());
        assertEquals(DeviceType.SMARTPHONE, newcomer.getDeviceType());
    }

    @Test
    void parentIsLinkedWhenThatDeviceIsAlreadyKnown() throws Exception {
        String inv = INVENTORY.replace("\"name\": \"Not in K2SO\", \"type\": \"PHONE\"}",
                "\"name\": \"Not in K2SO\", \"type\": \"PHONE\", \"parent\": \"eero-kitchen\", \"link\": \"wireless\"}");
        Path file = dir.resolve("inv2.json");
        Files.writeString(file, inv);
        InventoryImportService inventory = new InventoryImportService(devices, settings, file.toString());
        Device newcomer = new Device();
        newcomer.setMacAddress("AA:BB:CC:00:00:99");

        inventory.applyListed(newcomer);

        assertEquals(byMac("68:4A:76:00:00:02").getId(), newcomer.getParentId());
        assertEquals(LinkType.WIRELESS, newcomer.getLinkType());
    }

    @Test
    void unlistedOrNoFileMeansNothingChanges() throws Exception {
        Device stranger = new Device();
        stranger.setMacAddress("7A:CC:31:4E:9C:04");

        assertFalse(withFile().applyListed(stranger));
        assertFalse(new InventoryImportService(devices, settings, dir.resolve("absent.json").toString()).applyListed(stranger));
        assertFalse(stranger.isKnown());
        assertNull(stranger.getCustomName());
    }

    @Test
    void unknownUnnamedDevicesInTheInventoryAreClaimedAtStartup() throws Exception {
        Device listed = new Device();
        listed.setMacAddress("AA:BB:CC:00:00:99");
        em.persistAndFlush(listed);
        Device named = byMac("3C:FA:06:00:00:07");         // "old name", not known: user named it
        Device other = new Device();
        other.setMacAddress("7A:CC:31:4E:9C:04");
        em.persistAndFlush(other);

        int claimed = withFile().applyToUnclaimed();

        assertEquals(1, claimed);
        assertTrue(byMac("AA:BB:CC:00:00:99").isKnown());
        assertEquals("old name", byMac(named.getMacAddress()).getCustomName());
        assertFalse(byMac("7A:CC:31:4E:9C:04").isKnown());
    }

    @Test
    void startupClaimRespectsHandSetTopologyAndClaimsEachMacOnce() throws Exception {
        Device placed = new Device();
        placed.setMacAddress("AA:BB:CC:00:00:99");
        placed.setParentId(byMac("68:4A:76:00:00:02").getId()); // placed by hand on the device page
        em.persistAndFlush(placed);
        InventoryImportService inventory = withFile();

        assertEquals(0, inventory.applyToUnclaimed());

        Device fresh = byMac("AA:BB:CC:00:00:99");
        fresh.setParentId(null);
        devices.saveAndFlush(fresh);
        assertEquals(1, inventory.applyToUnclaimed());
        Device unmarked = byMac("AA:BB:CC:00:00:99");
        unmarked.setKnown(false);
        unmarked.setCustomName(null);
        unmarked.setParentId(null);
        unmarked.setLinkType(null);
        unmarked.setRole(null);
        devices.saveAndFlush(unmarked);

        assertEquals(0, inventory.applyToUnclaimed(), "un-marked by the user: not claimed again");
    }
}
