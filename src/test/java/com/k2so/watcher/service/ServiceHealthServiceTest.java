package com.k2so.watcher.service;

import com.k2so.watcher.model.HostedService;
import com.k2so.watcher.model.ServiceStatus;
import com.k2so.watcher.repository.HostedServiceRepository;
import org.junit.jupiter.api.Test;

import java.net.InetAddress;
import java.net.ServerSocket;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ServiceHealthServiceTest {

    private final HostedServiceRepository repository = mock(HostedServiceRepository.class);
    private final ServiceHealthService health = new ServiceHealthService(repository, 500);

    @Test
    void probeReportsUpWhenSomethingListens() throws Exception {
        try (ServerSocket server = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            assertEquals(ServiceStatus.UP, health.probe("http://127.0.0.1:" + server.getLocalPort() + "/x"));
        }
    }

    @Test
    void probeReportsDownWhenNothingListens() throws Exception {
        int port;
        try (ServerSocket server = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            port = server.getLocalPort();
        }
        assertEquals(ServiceStatus.DOWN, health.probe("http://127.0.0.1:" + port));
    }

    @Test
    void statusIsUnknownBeforeFirstCheck() {
        assertEquals(ServiceStatus.UNKNOWN, health.statusOf(42L));
    }

    @Test
    void checkAllRecordsEachServiceAndDropsRemovedOnes() throws Exception {
        try (ServerSocket server = new ServerSocket(0, 5, InetAddress.getLoopbackAddress())) {
            HostedService up = service(1L, "http://127.0.0.1:" + server.getLocalPort());
            HostedService down = service(2L, "http://127.0.0.1:1");
            when(repository.findByEnabledTrue()).thenReturn(List.of(up, down));
            health.checkAll();

            assertEquals(ServiceStatus.UP, health.statusOf(1L));
            assertEquals(ServiceStatus.DOWN, health.statusOf(2L));

            when(repository.findByEnabledTrue()).thenReturn(List.of(up));
            health.checkAll();
            assertEquals(ServiceStatus.UNKNOWN, health.statusOf(2L));
            assertEquals(1, health.snapshot().statuses().size());
        }
    }

    private static HostedService service(Long id, String url) {
        HostedService s = new HostedService("s" + id, url, null, "builtin/generic.svg", 0);
        s.setId(id);
        return s;
    }
}
