package com.k2so.watcher.service;

import com.k2so.watcher.model.HostedService;
import com.k2so.watcher.model.ServiceHost;
import com.k2so.watcher.repository.HostedServiceRepository;
import com.k2so.watcher.repository.ServiceHostRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

@DataJpaTest
class ServiceCatalogSeederTest {

    @Autowired
    private ServiceHostRepository hostRepository;

    @Autowired
    private HostedServiceRepository serviceRepository;

    @Test
    void seedsFourHostsAndSixteenServicesOnEmptyDatabase() {
        new ServiceCatalogSeeder(hostRepository).run(null);

        assertEquals(4, hostRepository.count());
        assertEquals(16, serviceRepository.count());
    }

    @Test
    void seedsPublicUrlsForTunnelledServices() {
        new ServiceCatalogSeeder(hostRepository).run(null);

        List<String> publicUrls = serviceRepository.findAll().stream()
                .map(HostedService::getPublicUrl).filter(u -> u != null).sorted().toList();
        assertEquals(List.of("https://formeval.smiousse.net", "https://gymbuddy.smiousse.net",
                "https://karakeep.smiousse.net", "https://splitfriend.smiousse.net",
                "https://vault.smiousse.net"), publicUrls);
    }

    @Test
    void doesNothingWhenHostsAlreadyExist() {
        hostRepository.save(new ServiceHost("Mine", "10.0.0.9", "OTHER", "builtin/docker.svg", 0));

        new ServiceCatalogSeeder(hostRepository).run(null);

        assertEquals(1, hostRepository.count());
        assertEquals(0, serviceRepository.count());
    }

    @Test
    void everySeededUrlIsValid() {
        new ServiceCatalogSeeder(hostRepository).run(null);

        serviceRepository.findAll().forEach(s -> {
            ServiceUrlValidator.requireUrl(s.getUrl(), "URL");
            ServiceUrlValidator.optionalUrl(s.getPublicUrl(), "Public URL");
            assertTrue(s.getIconKey().startsWith("builtin/"), s.getName());
        });
    }
}
