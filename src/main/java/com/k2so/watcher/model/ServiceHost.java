package com.k2so.watcher.model;

import jakarta.persistence.*;

import java.util.ArrayList;
import java.util.List;

/**
 * A machine in the homelab that runs one or more {@link HostedService}s.
 * Shown as a host node on the dashboard services map.
 */
@Entity
@Table(name = "service_hosts")
public class ServiceHost {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 100)
    private String name;

    @Column(name = "ip_address", nullable = false, length = 64)
    private String ipAddress;

    /** Stored as text (not an enum column) so new kinds never need a constraint migration. */
    @Column(nullable = false, length = 32)
    private String kind;

    @Column(name = "icon_key", nullable = false, length = 200)
    private String iconKey;

    @Column(name = "sort_order", nullable = false)
    private int sortOrder;

    @OneToMany(mappedBy = "host", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("sortOrder ASC, id ASC")
    private List<HostedService> services = new ArrayList<>();

    public ServiceHost() {
    }

    public ServiceHost(String name, String ipAddress, String kind, String iconKey, int sortOrder) {
        this.name = name;
        this.ipAddress = ipAddress;
        this.kind = HostKind.fromString(kind).name();
        this.iconKey = iconKey;
        this.sortOrder = sortOrder;
    }

    public HostedService addService(HostedService service) {
        service.setHost(this);
        services.add(service);
        return service;
    }

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public String getIpAddress() { return ipAddress; }
    public void setIpAddress(String ipAddress) { this.ipAddress = ipAddress; }
    public HostKind getKind() { return HostKind.fromString(kind); }
    public void setKind(HostKind kind) { this.kind = kind.name(); }
    public String getIconKey() { return iconKey; }
    public void setIconKey(String iconKey) { this.iconKey = iconKey; }
    public int getSortOrder() { return sortOrder; }
    public void setSortOrder(int sortOrder) { this.sortOrder = sortOrder; }
    public List<HostedService> getServices() { return services; }
}
