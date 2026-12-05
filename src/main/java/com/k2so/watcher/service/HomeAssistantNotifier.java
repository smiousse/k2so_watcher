package com.k2so.watcher.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.regex.Pattern;

/**
 * Sends notifications through a Home Assistant notify service
 * ({@code POST /api/services/notify/<service>}) with a long-lived access token.
 * Configured by HA_URL, HA_TOKEN and HA_NOTIFY_SERVICE; without URL or token it is off.
 * The token never appears in logs or results.
 */
@Service
public class HomeAssistantNotifier {

    private static final Logger log = LoggerFactory.getLogger(HomeAssistantNotifier.class);
    private static final Pattern SERVICE = Pattern.compile("[a-z0-9_]+");

    public record Notification(String title, String message, String url) {
    }

    public record Result(boolean ok, String message) {
    }

    private final String baseUrl;
    /** scheme://host:port only, for messages and logs. */
    private final String origin;
    private final String token;
    private final String service;
    private final Duration timeout;
    private final HttpClient http;
    private final ObjectMapper json = new ObjectMapper();

    public HomeAssistantNotifier(@Value("${k2so.notifications.home-assistant.url:}") String baseUrl,
                                 @Value("${k2so.notifications.home-assistant.token:}") String token,
                                 @Value("${k2so.notifications.home-assistant.notify-service:notify}") String service,
                                 @Value("${k2so.notifications.home-assistant.timeout-ms:5000}") int timeoutMs) {
        this.baseUrl = trimSlash(baseUrl == null ? "" : baseUrl.trim());
        this.origin = this.baseUrl.isEmpty() ? "" : origin(this.baseUrl);
        this.token = token == null ? "" : token.trim();
        if (!this.token.matches("[\\x21-\\x7E]*")) {
            // never echo the value: it is a secret
            throw new IllegalArgumentException("HA_TOKEN contains spaces or control characters");
        }
        this.service = normalizeService(service);
        this.timeout = Duration.ofMillis(timeoutMs);
        this.http = HttpClient.newBuilder().connectTimeout(timeout).build();
    }

    private static String normalizeService(String raw) {
        String s = raw == null || raw.isBlank() ? "notify" : raw.trim();
        if (s.startsWith("notify.")) {
            s = s.substring("notify.".length());
        }
        if (!SERVICE.matcher(s).matches()) {
            throw new IllegalArgumentException("HA_NOTIFY_SERVICE must look like mobile_app_pixel_10_pro, got '" + raw + "'");
        }
        return s;
    }

    /** Checks HA_URL (http(s), a host, no user info, no query) and returns scheme://host:port. */
    private static String origin(String url) {
        URI uri;
        try {
            uri = new URI(url);
        } catch (URISyntaxException e) {
            throw new IllegalArgumentException("HA_URL is not a valid URL");
        }
        String scheme = uri.getScheme();
        if (!("http".equals(scheme) || "https".equals(scheme)) || uri.getHost() == null) {
            throw new IllegalArgumentException("HA_URL must look like http://10.40.30.133:8123");
        }
        if (uri.getRawUserInfo() != null || uri.getRawQuery() != null || uri.getRawFragment() != null) {
            throw new IllegalArgumentException("HA_URL must not carry credentials, a query or a fragment");
        }
        return scheme + "://" + uri.getHost() + (uri.getPort() >= 0 ? ":" + uri.getPort() : "");
    }

    private static String trimSlash(String url) {
        return url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
    }

    public boolean isConfigured() {
        return !baseUrl.isEmpty() && !token.isEmpty();
    }

    /** Where notifications go, for the settings page: "notify.x on http://host:8123". */
    public String describe() {
        return isConfigured() ? "notify." + service + " on " + origin : "not configured";
    }

    public Result send(Notification notification) {
        if (!isConfigured()) {
            return new Result(false, "Home Assistant is not configured (set HA_URL and HA_TOKEN)");
        }
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create(baseUrl + "/api/services/notify/" + service))
                    .timeout(timeout)
                    .header("Authorization", "Bearer " + token)
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(body(notification), StandardCharsets.UTF_8))
                    .build();
            HttpResponse<Void> response = http.send(request, HttpResponse.BodyHandlers.discarding());
            if (response.statusCode() / 100 == 2) {
                return new Result(true, "Sent to notify." + service);
            }
            log.warn("Home Assistant notify.{} answered HTTP {}", service, response.statusCode());
            return new Result(false, "Home Assistant answered HTTP " + response.statusCode()
                    + (response.statusCode() == 401 ? " (check HA_TOKEN)" : response.statusCode() == 400
                    ? " (check HA_NOTIFY_SERVICE)" : ""));
        } catch (IOException e) {
            log.warn("Could not reach Home Assistant at {}: {}", origin, e.getClass().getSimpleName());
            return new Result(false, "Could not reach Home Assistant at " + origin + " (" + e.getClass().getSimpleName() + ")");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new Result(false, "Interrupted while sending");
        } catch (RuntimeException e) {
            // the message may quote the request (and so the token): do not pass it on
            log.warn("Home Assistant request rejected: {}", e.getClass().getSimpleName());
            return new Result(false, "Invalid Home Assistant request configuration");
        }
    }

    private String body(Notification n) throws JsonProcessingException {
        ObjectNode root = json.createObjectNode();
        root.put("title", n.title());
        root.put("message", n.message());
        ObjectNode data = root.putObject("data");
        data.put("tag", "k2so-devices");
        data.put("group", "k2so");
        if (n.url() != null && !n.url().isBlank()) {
            data.put("url", n.url());          // iOS companion app
            data.put("clickAction", n.url());  // Android companion app
        }
        return json.writeValueAsString(root);
    }
}
