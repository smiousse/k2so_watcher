package com.k2so.watcher.service;

import com.k2so.watcher.dto.HostForm;
import com.k2so.watcher.dto.ServiceForm;
import com.k2so.watcher.dto.ServiceMapView;
import com.k2so.watcher.model.HostKind;
import com.k2so.watcher.model.HostedService;
import com.k2so.watcher.model.ServiceHost;
import com.k2so.watcher.repository.HostedServiceRepository;
import com.k2so.watcher.repository.ServiceHostRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.autoconfigure.orm.jpa.TestEntityManager;

import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

@DataJpaTest
class ServiceCatalogServiceTest {

    private static final String ICON = "builtin/docker.svg";

    @Autowired
    private ServiceHostRepository hostRepository;
    @Autowired
    private HostedServiceRepository serviceRepository;
    @Autowired
    private TestEntityManager em;

    @TempDir
    Path icons;

    private ServiceCatalogService catalog;

    @BeforeEach
    void setUp() {
        ServiceHealthService health = new ServiceHealthService(mock(HostedServiceRepository.class), 100);
        catalog = new ServiceCatalogService(hostRepository, serviceRepository,
                new ServiceIconCatalog(icons.toString()), health);
    }

    private ServiceHost host(String name) {
        return catalog.createHost(new HostForm(name, "10.40.30.10", "DOCKER", ICON));
    }

    private ServiceForm form(String name, String url, String publicUrl) {
        return new ServiceForm(name, url, publicUrl, ICON, true);
    }

    private void flush() {
        em.flush();
        em.clear();
    }

    @Test
    void createsHostWithTrimmedFields() {
        ServiceHost h = catalog.createHost(new HostForm("  NAS ", " 10.40.30.20 ", "proxmox", ICON));
        assertEquals("NAS", h.getName());
        assertEquals("10.40.30.20", h.getIpAddress());
        assertEquals(HostKind.PROXMOX, h.getKind());
    }

    @Test
    void rejectsHostWithoutName() {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> catalog.createHost(new HostForm(" ", "10.0.0.1", "DOCKER", ICON)));
        assertEquals("Host name is required", e.getMessage());
    }

    @Test
    void rejectsHostWithBadAddress() {
        assertThrows(IllegalArgumentException.class,
                () -> catalog.createHost(new HostForm("x", "10.0.0.1/../", "DOCKER", ICON)));
    }

    @Test
    void rejectsUnknownIcon() {
        assertThrows(IllegalArgumentException.class,
                () -> catalog.createHost(new HostForm("x", "10.0.0.1", "DOCKER", "builtin/missing.svg")));
    }

    @Test
    void rejectsScriptUrlOnService() {
        ServiceHost h = host("A");
        assertThrows(IllegalArgumentException.class,
                () -> catalog.createService(h.getId(), form("Bad", "javascript:alert(1)", null)));
        assertThrows(IllegalArgumentException.class,
                () -> catalog.createService(h.getId(), form("Bad", "http://10.0.0.1", "javascript:alert(1)")));
    }

    @Test
    void mapListsEnabledServicesWithCounts() {
        ServiceHost h = host("A");
        catalog.createService(h.getId(), form("One", "http://10.0.0.1:1", "https://one.example.net"));
        catalog.createService(h.getId(), form("Two", "http://10.0.0.1:2", " "));
        catalog.createService(h.getId(), new ServiceForm("Off", "http://10.0.0.1:3", null, ICON, false));
        flush();

        ServiceMapView map = catalog.buildMap();

        assertEquals(1, map.hosts().size());
        assertEquals(List.of("One", "Two"), map.hosts().get(0).services().stream()
                .map(ServiceMapView.Service::name).toList());
        assertEquals(2, map.serviceCount());
        assertEquals(1, map.publicCount());
        assertNull(map.hosts().get(0).services().get(1).publicUrl());
        assertEquals("UNKNOWN", map.hosts().get(0).services().get(0).status());
        assertEquals("/icons/builtin/docker.svg", map.hosts().get(0).iconUrl());
    }

    @Test
    void movesServicesWithinHost() {
        ServiceHost h = host("A");
        HostedService one = catalog.createService(h.getId(), form("One", "http://10.0.0.1:1", null));
        catalog.createService(h.getId(), form("Two", "http://10.0.0.1:2", null));
        flush();

        catalog.moveService(one.getId(), 1);
        flush();

        assertEquals(List.of("Two", "One"), catalog.buildMap().hosts().get(0).services().stream()
                .map(ServiceMapView.Service::name).toList());
    }

    @Test
    void moveBeyondEdgesIsIgnored() {
        ServiceHost a = host("A");
        host("B");
        flush();

        catalog.moveHost(a.getId(), -1);
        flush();

        assertEquals(List.of("A", "B"), catalog.buildMap().hosts().stream().map(ServiceMapView.Host::name).toList());
    }

    @Test
    void movesHosts() {
        host("A");
        ServiceHost b = host("B");
        flush();

        catalog.moveHost(b.getId(), -1);
        flush();

        assertEquals(List.of("B", "A"), catalog.buildMap().hosts().stream().map(ServiceMapView.Host::name).toList());
    }

    @Test
    void deletingHostRemovesItsServices() {
        ServiceHost h = host("A");
        catalog.createService(h.getId(), form("One", "http://10.0.0.1:1", null));
        flush();

        catalog.deleteHost(h.getId());
        flush();

        assertEquals(0, hostRepository.count());
        assertEquals(0, serviceRepository.count());
    }

    @Test
    void deletingServiceKeepsHost() {
        ServiceHost h = host("A");
        HostedService s = catalog.createService(h.getId(), form("One", "http://10.0.0.1:1", null));
        flush();

        catalog.deleteService(s.getId());
        flush();

        assertEquals(1, hostRepository.count());
        assertEquals(0, serviceRepository.count());
    }

    @Test
    void updateServiceChangesFields() {
        ServiceHost h = host("A");
        HostedService s = catalog.createService(h.getId(), form("One", "http://10.0.0.1:1", null));
        flush();

        catalog.updateService(s.getId(), form("Uno", "https://10.0.0.1:2", "https://uno.example.net"));
        flush();

        HostedService saved = serviceRepository.findById(s.getId()).orElseThrow();
        assertEquals("Uno", saved.getName());
        assertEquals("https://uno.example.net", saved.getPublicUrl());
    }

    @Test
    void changingUrlForgetsLastStatus() {
        ServiceHealthService health = org.mockito.Mockito.mock(ServiceHealthService.class);
        ServiceCatalogService withMock = new ServiceCatalogService(hostRepository, serviceRepository,
                new ServiceIconCatalog(icons.toString()), health);
        ServiceHost h = host("A");
        HostedService s = withMock.createService(h.getId(), form("One", "http://10.0.0.1:1", null));

        withMock.updateService(s.getId(), form("One", "http://10.0.0.1:1", null));
        org.mockito.Mockito.verify(health, org.mockito.Mockito.never()).forget(s.getId());

        withMock.updateService(s.getId(), form("One", "http://10.0.0.1:2", null));
        org.mockito.Mockito.verify(health).forget(s.getId());
    }

    @Test
    void unknownIdsGiveClearMessage() {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> catalog.deleteHost(999L));
        assertEquals("Host 999 no longer exists", e.getMessage());
    }
}
