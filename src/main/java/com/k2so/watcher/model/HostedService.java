package com.k2so.watcher.model;

import jakarta.persistence.*;

/**
 * A web application running on a {@link ServiceHost}. Shown as a clickable
 * service node on the dashboard services map.
 */
@Entity
@Table(name = "hosted_services")
public class HostedService {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "host_id", nullable = false)
    private ServiceHost host;

    @Column(nullable = false, length = 100)
    private String name;

    /** Address on the local network; what a click on the node opens. */
    @Column(nullable = false, length = 500)
    private String url;

    /** Optional address reachable from the internet (e.g. through a Cloudflare tunnel). */
    @Column(name = "public_url", length = 500)
    private String publicUrl;

    @Column(name = "icon_key", nullable = false, length = 200)
    private String iconKey;

    @Column(name = "sort_order", nullable = false)
    private int sortOrder;

    @Column(nullable = false)
    private boolean enabled = true;

    public HostedService() {
    }

    public HostedService(String name, String url, String publicUrl, String iconKey, int sortOrder) {
        this.name = name;
        this.url = url;
        this.publicUrl = publicUrl;
        this.iconKey = iconKey;
        this.sortOrder = sortOrder;
    }

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public ServiceHost getHost() { return host; }
    public void setHost(ServiceHost host) { this.host = host; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public String getUrl() { return url; }
    public void setUrl(String url) { this.url = url; }
    public String getPublicUrl() { return publicUrl; }
    public void setPublicUrl(String publicUrl) { this.publicUrl = publicUrl; }
    public String getIconKey() { return iconKey; }
    public void setIconKey(String iconKey) { this.iconKey = iconKey; }
    public int getSortOrder() { return sortOrder; }
    public void setSortOrder(int sortOrder) { this.sortOrder = sortOrder; }
    public boolean isEnabled() { return enabled; }
    public void setEnabled(boolean enabled) { this.enabled = enabled; }
}
