package com.k2so.watcher.config;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.Ordered;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Lightweight CSRF protection for an application without authentication.
 * <p>
 * State-changing requests (POST, PUT, PATCH, DELETE) sent by a browser carry an
 * {@code Origin} (or at least a {@code Referer}) header. If that header points to
 * a different host:port than the one the request was sent to, the request came
 * from another site and is rejected with 403.
 * <p>
 * Requests with neither header (curl, scripts) are allowed: they cannot be
 * forged by a third-party web page.
 * <p>
 * To defeat DNS rebinding (an attacker domain resolved to this server's LAN IP),
 * every request must also target a known host: an IP literal, {@code localhost},
 * this machine's hostname, or a name listed in {@code k2so.allowed-hosts}
 * (env {@code ALLOWED_HOSTS}, comma separated).
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class SameOriginFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(SameOriginFilter.class);
    private static final Set<String> UNSAFE_METHODS = Set.of("POST", "PUT", "PATCH", "DELETE");
    private static final Pattern IPV4 = Pattern.compile("^\\d{1,3}(\\.\\d{1,3}){3}$");

    private final Set<String> allowedHosts;

    public SameOriginFilter(@Value("${k2so.allowed-hosts:}") String configuredHosts) {
        Set<String> hosts = Arrays.stream(configuredHosts.split(","))
                .map(h -> h.trim().toLowerCase(Locale.ROOT))
                .filter(h -> !h.isEmpty())
                .collect(Collectors.toCollection(HashSet::new));
        hosts.add("localhost");
        localHostName().ifPresent(hosts::add);
        this.allowedHosts = Set.copyOf(hosts);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain chain) throws ServletException, IOException {
        if (!isAllowedHost(request.getHeader(HttpHeaders.HOST))) {
            log.warn("Blocked request to unknown host '{}' {} {}", request.getHeader(HttpHeaders.HOST),
                    request.getMethod(), request.getRequestURI());
            response.sendError(HttpServletResponse.SC_FORBIDDEN, "Unknown host");
            return;
        }

        if (!UNSAFE_METHODS.contains(request.getMethod().toUpperCase(Locale.ROOT))) {
            chain.doFilter(request, response);
            return;
        }

        String source = request.getHeader(HttpHeaders.ORIGIN);
        if (source == null) {
            source = request.getHeader(HttpHeaders.REFERER);
        }

        if (source == null || isSameOrigin(source, request)) {
            chain.doFilter(request, response);
            return;
        }

        log.warn("Blocked cross-origin {} {} from {}", request.getMethod(), request.getRequestURI(), source);
        response.sendError(HttpServletResponse.SC_FORBIDDEN, "Cross-origin request blocked");
    }

    private boolean isAllowedHost(String hostHeader) {
        if (hostHeader == null || hostHeader.isBlank()) {
            return false;
        }
        try {
            String host = URI.create("http://" + hostHeader.trim()).getHost();
            if (host == null) {
                return false;
            }
            host = host.toLowerCase(Locale.ROOT);
            return host.startsWith("[") || IPV4.matcher(host).matches() || allowedHosts.contains(host);
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private static Optional<String> localHostName() {
        try {
            String name = InetAddress.getLocalHost().getHostName().toLowerCase(Locale.ROOT);
            return IPV4.matcher(name).matches() ? Optional.empty() : Optional.of(name);
        } catch (UnknownHostException e) {
            log.debug("Could not resolve local hostname", e);
            return Optional.empty();
        }
    }

    private boolean isSameOrigin(String source, HttpServletRequest request) {
        String host = request.getHeader(HttpHeaders.HOST);
        if (host == null || host.isBlank()) {
            return false;
        }
        try {
            URI sourceUri = URI.create(source.trim());
            if (sourceUri.getHost() == null) {
                return false; // e.g. "null" origin from sandboxed iframes or file://
            }
            String sourceAuthority = normalize(sourceUri.getHost(), sourceUri.getPort(), sourceUri.getScheme());
            String targetAuthority = normalizeHostHeader(host, sourceUri.getScheme());
            return sourceAuthority.equals(targetAuthority);
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private String normalizeHostHeader(String hostHeader, String scheme) {
        URI target = URI.create("http://" + hostHeader.trim());
        return normalize(target.getHost(), target.getPort(), scheme);
    }

    private String normalize(String host, int port, String scheme) {
        int effectivePort = port != -1 ? port : defaultPort(scheme);
        return host.toLowerCase(Locale.ROOT) + ":" + effectivePort;
    }

    private int defaultPort(String scheme) {
        return "https".equalsIgnoreCase(scheme) ? 443 : 80;
    }
}
