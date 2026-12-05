package com.k2so.watcher.service;

import com.k2so.watcher.model.HostedService;
import com.k2so.watcher.model.ServiceStatus;
import com.k2so.watcher.repository.HostedServiceRepository;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.*;

/**
 * Checks every enabled service in the background and remembers whether it answered.
 * <p>
 * The check is a plain TCP connect to the service's host and port: it tells whether
 * something is listening without dealing with self-signed certificates (Proxmox,
 * Portainer) or login redirects.
 */
@Service
public class ServiceHealthService {

    private static final Logger log = LoggerFactory.getLogger(ServiceHealthService.class);

    private final HostedServiceRepository serviceRepository;
    private final int timeoutMillis;
    private final ExecutorService executor;
    private final Map<Long, ServiceStatus> statuses = new ConcurrentHashMap<>();
    private volatile Instant lastCheck;

    public ServiceHealthService(HostedServiceRepository serviceRepository,
                                @Value("${k2so.services.health-timeout-ms:3000}") int timeoutMillis) {
        this.serviceRepository = serviceRepository;
        this.timeoutMillis = timeoutMillis;
        this.executor = Executors.newFixedThreadPool(8, r -> {
            Thread t = new Thread(r, "service-health");
            t.setDaemon(true);
            return t;
        });
    }

    public record Snapshot(Instant checkedAt, Map<Long, ServiceStatus> statuses) {
    }

    @Scheduled(initialDelayString = "${k2so.services.health-initial-delay-ms:5000}",
            fixedDelayString = "${k2so.services.health-interval-ms:60000}")
    public void checkAll() {
        List<HostedService> services = serviceRepository.findByEnabledTrue();
        Map<Long, Future<ServiceStatus>> pending = new ConcurrentHashMap<>();
        services.forEach(s -> pending.put(s.getId(), executor.submit(() -> probe(s.getUrl()))));

        Map<Long, ServiceStatus> fresh = new ConcurrentHashMap<>();
        pending.forEach((id, future) -> fresh.put(id, await(future)));
        statuses.keySet().retainAll(fresh.keySet());
        statuses.putAll(fresh);
        lastCheck = Instant.now();
        log.debug("Health check done: {} services, {} down", fresh.size(),
                fresh.values().stream().filter(ServiceStatus.DOWN::equals).count());
    }

    /** Drops the last result, e.g. after a service's URL changed; it shows as unknown until the next check. */
    public void forget(Long serviceId) {
        statuses.remove(serviceId);
    }

    public ServiceStatus statusOf(Long serviceId) {
        return statuses.getOrDefault(serviceId, ServiceStatus.UNKNOWN);
    }

    public Snapshot snapshot() {
        return new Snapshot(lastCheck, Map.copyOf(statuses));
    }

    ServiceStatus probe(String url) {
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(ServiceUrlValidator.host(url), ServiceUrlValidator.port(url)),
                    timeoutMillis);
            return ServiceStatus.UP;
        } catch (IOException | IllegalArgumentException e) {
            return ServiceStatus.DOWN;
        }
    }

    private ServiceStatus await(Future<ServiceStatus> future) {
        try {
            return future.get(timeoutMillis + 2000L, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return ServiceStatus.UNKNOWN;
        } catch (ExecutionException | TimeoutException e) {
            future.cancel(true);
            return ServiceStatus.DOWN;
        }
    }

    @PreDestroy
    void shutdown() {
        executor.shutdownNow();
    }
}
