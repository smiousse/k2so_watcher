package com.k2so.watcher.service;

import com.k2so.watcher.model.Device;
import com.k2so.watcher.model.DeviceRole;
import com.k2so.watcher.model.DeviceType;
import com.k2so.watcher.model.LinkType;
import com.k2so.watcher.repository.DeviceRepository;
import com.k2so.watcher.repository.DeviceServiceUrlRepository;
import com.k2so.watcher.repository.ScanResultRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.autoconfigure.orm.jpa.TestEntityManager;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

@DataJpaTest
class DeviceTopologyUpdateTest {

    @Autowired
    private DeviceRepository devices;
    @Autowired
    private DeviceServiceUrlRepository urls;
    @Autowired
    private ScanResultRepository scanResults;
    @Autowired
    private TestEntityManager em;

    private DeviceService service;
    private Device router;
    private Device ap;
    private Device phone;

    @BeforeEach
    void setUp() {
        service = new DeviceService(devices, urls, scanResults, mock(AIIdentificationService.class));
        router = persist("AA:00:00:00:00:01", DeviceType.ROUTER, null);
        ap = persist("AA:00:00:00:00:02", DeviceType.ACCESS_POINT, router.getId());
        phone = persist("AA:00:00:00:00:03", DeviceType.SMARTPHONE, null);
    }

    private Device persist(String mac, DeviceType type, Long parentId) {
        Device d = new Device();
        d.setMacAddress(mac);
        d.setDeviceType(type);
        d.setParentId(parentId);
        return em.persistAndFlush(d);
    }

    @Test
    void setsParentRoleAndLink() {
        service.updateTopology(phone.getId(), DeviceRole.CLIENT, ap.getId(), LinkType.WIRELESS);

        Device d = devices.findById(phone.getId()).orElseThrow();
        assertEquals(ap.getId(), d.getParentId());
        assertEquals(DeviceRole.CLIENT, d.getStoredRole());
        assertEquals(LinkType.WIRELESS, d.getLinkType());
    }

    @Test
    void nullsMeanAutomatic() {
        service.updateTopology(ap.getId(), null, null, null);

        Device d = devices.findById(ap.getId()).orElseThrow();
        assertNull(d.getParentId());
        assertNull(d.getStoredRole());
        assertEquals(DeviceRole.ACCESS_POINT, d.getRole());
        assertNull(d.getLinkType());
    }

    @Test
    void rejectsSelfMissingParentAndCycles() {
        assertThrows(IllegalArgumentException.class,
                () -> service.updateTopology(ap.getId(), null, ap.getId(), null));
        assertThrows(IllegalArgumentException.class,
                () -> service.updateTopology(ap.getId(), null, 999_999L, null));
        assertThrows(IllegalArgumentException.class,
                () -> service.updateTopology(router.getId(), null, ap.getId(), null));
    }

    @Test
    void deletingAParentReleasesItsChildren() {
        service.deleteDevice(router.getId());
        em.flush();
        em.clear();

        assertNull(devices.findById(ap.getId()).orElseThrow().getParentId());
    }

    @Test
    void routerCannotBeGivenAParent() {
        Device sw = persist("AA:00:00:00:00:04", DeviceType.SWITCH, null);

        assertThrows(IllegalArgumentException.class,
                () -> service.updateTopology(router.getId(), null, sw.getId(), null));
        assertThrows(IllegalArgumentException.class,
                () -> service.updateTopology(phone.getId(), DeviceRole.ROUTER, ap.getId(), null));
    }

    @Test
    void parentCandidatesKeepTheCurrentParentEvenWhenItIsAClient() {
        Device pc = persist("AA:00:00:00:00:05", DeviceType.COMPUTER, null);
        Device vm = persist("AA:00:00:00:00:06", DeviceType.SERVER, pc.getId());

        assertTrue(service.getParentCandidates(vm.getId()).stream().anyMatch(d -> d.getId().equals(pc.getId())));
        assertFalse(service.getParentCandidates(phone.getId()).stream().anyMatch(d -> d.getId().equals(pc.getId())));
    }
}
