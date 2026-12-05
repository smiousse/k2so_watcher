package com.k2so.watcher.service;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.Locale;

/**
 * Validates service URLs before they are stored. Only absolute http/https URLs
 * with a host are accepted, so a stored link can never run script
 * ({@code javascript:}, {@code data:}) when clicked on the dashboard.
 */
public final class ServiceUrlValidator {

    public static final int MAX_LENGTH = 500;

    private ServiceUrlValidator() {
    }

    public static String requireUrl(String value, String label) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(label + " is required");
        }
        String url = value.trim();
        if (url.length() > MAX_LENGTH) {
            throw new IllegalArgumentException(label + " must be " + MAX_LENGTH + " characters or fewer");
        }
        URI uri = parse(url, label);
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        if (!scheme.equals("http") && !scheme.equals("https")) {
            throw new IllegalArgumentException(label + " must start with http:// or https://");
        }
        if (uri.getHost() == null || uri.getHost().isBlank()) {
            throw new IllegalArgumentException(label + " must include a host, for example http://10.40.30.10:8080");
        }
        return url;
    }

    public static String optionalUrl(String value, String label) {
        return value == null || value.isBlank() ? null : requireUrl(value, label);
    }

    /** Port the URL points at, defaulting from the scheme. Assumes a validated URL. */
    public static int port(String url) {
        URI uri = URI.create(url.trim());
        if (uri.getPort() != -1) {
            return uri.getPort();
        }
        return "https".equalsIgnoreCase(uri.getScheme()) ? 443 : 80;
    }

    public static String host(String url) {
        return URI.create(url.trim()).getHost();
    }

    private static URI parse(String url, String label) {
        try {
            return new URI(url);
        } catch (URISyntaxException e) {
            throw new IllegalArgumentException(label + " is not a valid URL");
        }
    }
}
