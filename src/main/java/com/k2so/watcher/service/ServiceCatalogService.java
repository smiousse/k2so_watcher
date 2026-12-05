package com.k2so.watcher.service;

import com.k2so.watcher.dto.HostForm;
import com.k2so.watcher.dto.ServiceForm;
import com.k2so.watcher.dto.ServiceMapView;
import com.k2so.watcher.model.HostKind;
import com.k2so.watcher.model.HostedService;
import com.k2so.watcher.model.ServiceHost;
import com.k2so.watcher.repository.HostedServiceRepository;
import com.k2so.watcher.repository.ServiceHostRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Reads and edits the homelab services catalog (hosts and the services they run).
 * All input is validated here; invalid input raises {@link IllegalArgumentException}
 * with a message meant for the admin page.
 */
@Service
public class ServiceCatalogService {

    private static final int MAX_NAME = 100;
    private static final Pattern HOST_ADDRESS = Pattern.compile("^[A-Za-z0-9]([A-Za-z0-9.:-]{0,62})$");

    private final ServiceHostRepository hostRepository;
    private final HostedServiceRepository serviceRepository;
    private final ServiceIconCatalog iconCatalog;
    private final ServiceHealthService healthService;

    public ServiceCatalogService(ServiceHostRepository hostRepository, HostedServiceRepository serviceRepository,
                                 ServiceIconCatalog iconCatalog, ServiceHealthService healthService) {
        this.hostRepository = hostRepository;
        this.serviceRepository = serviceRepository;
        this.iconCatalog = iconCatalog;
        this.healthService = healthService;
    }

    @Transactional(readOnly = true)
    public ServiceMapView buildMap() {
        List<ServiceMapView.Host> hosts = new ArrayList<>();
        int serviceCount = 0;
        int publicCount = 0;
        for (ServiceHost host : hostRepository.findAllWithServices()) {
            List<ServiceMapView.Service> services = host.getServices().stream()
                    .filter(HostedService::isEnabled)
                    .map(this::toView)
                    .toList();
            serviceCount += services.size();
            publicCount += (int) services.stream().filter(s -> s.publicUrl() != null).count();
            hosts.add(new ServiceMapView.Host(host.getId(), host.getName(), host.getIpAddress(),
                    host.getKind().name(), host.getKind().getDisplayName(), iconCatalog.url(host.getIconKey()),
                    services));
        }
        return new ServiceMapView(hosts, serviceCount, publicCount);
    }

    @Transactional(readOnly = true)
    public List<ServiceHost> listHostsForAdmin() {
        List<ServiceHost> hosts = hostRepository.findAllWithServices();
        hosts.forEach(h -> h.getServices().size());
        return hosts;
    }

    @Transactional
    public ServiceHost createHost(HostForm form) {
        ServiceHost host = new ServiceHost();
        applyHost(host, form);
        host.setSortOrder((int) hostRepository.count());
        return hostRepository.save(host);
    }

    @Transactional
    public ServiceHost updateHost(Long id, HostForm form) {
        ServiceHost host = findHost(id);
        applyHost(host, form);
        return host;
    }

    @Transactional
    public void deleteHost(Long id) {
        hostRepository.delete(findHost(id));
        renumber(hostRepository.findAllWithServices());
    }

    @Transactional
    public void moveHost(Long id, int direction) {
        List<ServiceHost> hosts = new ArrayList<>(hostRepository.findAllWithServices());
        move(hosts, hosts.indexOf(findHost(id)), direction);
        renumber(hosts);
    }

    @Transactional
    public HostedService createService(Long hostId, ServiceForm form) {
        ServiceHost host = findHost(hostId);
        HostedService service = new HostedService();
        applyService(service, form);
        service.setSortOrder(host.getServices().size());
        host.addService(service);
        return serviceRepository.save(service);
    }

    @Transactional
    public HostedService updateService(Long id, ServiceForm form) {
        HostedService service = findService(id);
        String previousUrl = service.getUrl();
        applyService(service, form);
        if (!service.getUrl().equals(previousUrl)) {
            healthService.forget(id);
        }
        return service;
    }

    @Transactional
    public void deleteService(Long id) {
        HostedService service = findService(id);
        ServiceHost host = service.getHost();
        host.getServices().remove(service);
        renumberServices(host.getServices());
    }

    @Transactional
    public void moveService(Long id, int direction) {
        HostedService service = findService(id);
        List<HostedService> siblings = service.getHost().getServices();
        move(siblings, siblings.indexOf(service), direction);
        renumberServices(siblings);
    }

    private ServiceMapView.Service toView(HostedService s) {
        return new ServiceMapView.Service(s.getId(), s.getName(), s.getUrl(), s.getPublicUrl(),
                iconCatalog.url(s.getIconKey()), healthService.statusOf(s.getId()).name());
    }

    private void applyHost(ServiceHost host, HostForm form) {
        host.setName(requireName(form.name(), "Host name"));
        host.setIpAddress(requireAddress(form.ipAddress()));
        host.setKind(HostKind.fromString(form.kind()));
        host.setIconKey(requireIcon(form.iconKey()));
    }

    private void applyService(HostedService service, ServiceForm form) {
        service.setName(requireName(form.name(), "Service name"));
        service.setUrl(ServiceUrlValidator.requireUrl(form.url(), "Local URL"));
        service.setPublicUrl(ServiceUrlValidator.optionalUrl(form.publicUrl(), "Public URL"));
        service.setIconKey(requireIcon(form.iconKey()));
        service.setEnabled(form.isEnabled());
    }

    private String requireName(String value, String label) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(label + " is required");
        }
        String name = value.trim();
        if (name.length() > MAX_NAME) {
            throw new IllegalArgumentException(label + " must be " + MAX_NAME + " characters or fewer");
        }
        return name;
    }

    private String requireAddress(String value) {
        String address = value == null ? "" : value.trim();
        if (!HOST_ADDRESS.matcher(address).matches()) {
            throw new IllegalArgumentException("IP address must look like 10.40.30.243 or a host name");
        }
        return address;
    }

    private String requireIcon(String key) {
        if (!iconCatalog.exists(key)) {
            throw new IllegalArgumentException("Choose an icon from the list");
        }
        return key;
    }

    private ServiceHost findHost(Long id) {
        return hostRepository.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("Host " + id + " no longer exists"));
    }

    private HostedService findService(Long id) {
        return serviceRepository.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("Service " + id + " no longer exists"));
    }

    private static <T> void move(List<T> items, int index, int direction) {
        int target = index + Integer.signum(direction);
        if (index >= 0 && target >= 0 && target < items.size()) {
            Collections.swap(items, index, target);
        }
    }

    private static void renumber(List<ServiceHost> hosts) {
        for (int i = 0; i < hosts.size(); i++) {
            hosts.get(i).setSortOrder(i);
        }
    }

    private static void renumberServices(List<HostedService> services) {
        for (int i = 0; i < services.size(); i++) {
            services.get(i).setSortOrder(i);
        }
    }
}
