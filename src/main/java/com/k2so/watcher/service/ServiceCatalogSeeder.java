package com.k2so.watcher.service;

import com.k2so.watcher.model.HostedService;
import com.k2so.watcher.model.ServiceHost;
import com.k2so.watcher.repository.ServiceHostRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * Fills the services map with the homelab's known hosts and services the first
 * time the application starts. Runs only while the host table is empty, so
 * edits made later from the admin page are never overwritten.
 */
@Component
public class ServiceCatalogSeeder implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(ServiceCatalogSeeder.class);

    private final ServiceHostRepository hostRepository;

    public ServiceCatalogSeeder(ServiceHostRepository hostRepository) {
        this.hostRepository = hostRepository;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        if (hostRepository.count() > 0) {
            return;
        }
        List<ServiceHost> hosts = List.of(dockerMain(), dockerSecondary(), proxmox(), homeAssistant());
        hostRepository.saveAll(hosts);
        log.info("Seeded services map with {} hosts", hosts.size());
    }

    private static ServiceHost dockerMain() {
        ServiceHost host = new ServiceHost("Docker host", "10.40.30.243", "DOCKER", icon("docker.svg"), 0);
        add(host, "Immich", "http://10.40.30.243:2283", null, "immich.svg");
        add(host, "Nextcloud", "http://10.40.30.243:8080", null, "nextcloud.svg");
        add(host, "Vaultwarden", "http://10.40.30.243:8222", "https://vault.smiousse.net", "vaultwarden.svg");
        add(host, "Karakeep", "http://10.40.30.243:3001", "https://karakeep.smiousse.net", "karakeep.svg");
        add(host, "SearXNG", "http://10.40.30.243:7070", null, "searxng.svg");
        add(host, "Dockhand", "http://10.40.30.243:3005", null, "dockhand.svg");
        add(host, "Gym Buddy", "http://10.40.30.243:6969", "https://gymbuddy.smiousse.net", "gymbuddy.svg");
        add(host, "Form Eval", "http://10.40.30.243:7071", "https://formeval.smiousse.net", "formeval.png");
        add(host, "Finances", "http://10.40.30.243:6060", null, "finances.svg");
        add(host, "Split Friend", "http://10.40.30.243:9090", "https://splitfriend.smiousse.net", "splitfriend.png");
        return host;
    }

    private static ServiceHost dockerSecondary() {
        ServiceHost host = new ServiceHost("Docker host", "10.40.30.250", "DOCKER", icon("docker.svg"), 1);
        add(host, "K2SO Watcher", "http://10.40.30.250:8080", null, "k2so.svg");
        add(host, "Holohome", "http://10.40.30.250/holohome/", null, "holohome.svg");
        add(host, "Portainer", "https://10.40.30.250:9442", null, "portainer.svg");
        add(host, "SearXNG", "http://10.40.30.250:6060", null, "searxng.svg");
        return host;
    }

    private static ServiceHost proxmox() {
        ServiceHost host = new ServiceHost("Proxmox", "10.40.30.235", "PROXMOX", icon("proxmox.svg"), 2);
        add(host, "Proxmox VE", "https://10.40.30.235:8006", null, "proxmox.svg");
        return host;
    }

    private static ServiceHost homeAssistant() {
        ServiceHost host = new ServiceHost("Home Assistant", "10.40.30.133", "HOME_ASSISTANT",
                icon("home-assistant.svg"), 3);
        add(host, "Home Assistant", "http://10.40.30.133:8123", null, "home-assistant.svg");
        return host;
    }

    private static void add(ServiceHost host, String name, String url, String publicUrl, String iconFile) {
        host.addService(new HostedService(name, url, publicUrl, icon(iconFile), host.getServices().size()));
    }

    private static String icon(String file) {
        return ServiceIconCatalog.BUILTIN_PREFIX + file;
    }
}
