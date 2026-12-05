package com.k2so.watcher.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

class HomeAssistantNotifierTest {

    private HttpServer server;
    private final AtomicReference<String> path = new AtomicReference<>();
    private final AtomicReference<String> auth = new AtomicReference<>();
    private final AtomicReference<String> body = new AtomicReference<>();
    private volatile int status = 200;

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            path.set(exchange.getRequestURI().getPath());
            auth.set(exchange.getRequestHeaders().getFirst("Authorization"));
            body.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            exchange.sendResponseHeaders(status, -1);
            exchange.close();
        });
        server.start();
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    private String url() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @Test
    void postsToTheNotifyServiceWithTheToken() throws Exception {
        HomeAssistantNotifier notifier = new HomeAssistantNotifier(url() + "/", "secret-token", "mobile_app_pixel_10_pro", 2000);

        HomeAssistantNotifier.Result result = notifier.send(new HomeAssistantNotifier.Notification(
                "K2SO: unknown device", "2A:7A:35:10:28:8B at 10.40.30.57", "http://10.40.30.250:8080/devices/544"));

        assertTrue(result.ok(), result.message());
        assertEquals("/api/services/notify/mobile_app_pixel_10_pro", path.get());
        assertEquals("Bearer secret-token", auth.get());
        JsonNode json = new ObjectMapper().readTree(body.get());
        assertEquals("K2SO: unknown device", json.get("title").asText());
        assertEquals("2A:7A:35:10:28:8B at 10.40.30.57", json.get("message").asText());
        assertEquals("http://10.40.30.250:8080/devices/544", json.at("/data/clickAction").asText());
        assertEquals("http://10.40.30.250:8080/devices/544", json.at("/data/url").asText());
    }

    @Test
    void linkIsLeftOutWhenThereIsNone() throws Exception {
        HomeAssistantNotifier notifier = new HomeAssistantNotifier(url(), "t", "notify", 2000);

        notifier.send(new HomeAssistantNotifier.Notification("t", "m", null));

        assertTrue(new ObjectMapper().readTree(body.get()).at("/data/url").isMissingNode());
    }

    @Test
    void reportsAnHttpErrorWithoutLeakingTheToken() {
        status = 401;
        HomeAssistantNotifier notifier = new HomeAssistantNotifier(url(), "secret-token", "notify", 2000);

        HomeAssistantNotifier.Result result = notifier.send(new HomeAssistantNotifier.Notification("t", "m", null));

        assertFalse(result.ok());
        assertTrue(result.message().contains("401"));
        assertFalse(result.message().contains("secret-token"));
    }

    @Test
    void unreachableHomeAssistantIsAFailureNotAnException() {
        HomeAssistantNotifier notifier = new HomeAssistantNotifier("http://127.0.0.1:1", "t", "notify", 500);

        assertFalse(notifier.send(new HomeAssistantNotifier.Notification("t", "m", null)).ok());
    }

    @Test
    void notConfiguredWithoutUrlOrToken() {
        assertFalse(new HomeAssistantNotifier("", "t", "notify", 500).isConfigured());
        assertFalse(new HomeAssistantNotifier(url(), "", "notify", 500).isConfigured());
        assertFalse(new HomeAssistantNotifier("", "", "notify", 500)
                .send(new HomeAssistantNotifier.Notification("t", "m", null)).ok());
    }

    @Test
    void rejectsUnsafeSettings() {
        assertThrows(IllegalArgumentException.class, () -> new HomeAssistantNotifier(url(), "t", "../states", 500));
        assertThrows(IllegalArgumentException.class, () -> new HomeAssistantNotifier("ftp://ha", "t", "notify", 500));
        assertThrows(IllegalArgumentException.class, () -> new HomeAssistantNotifier("http://user:pw@ha:8123", "t", "notify", 500));
        assertThrows(IllegalArgumentException.class, () -> new HomeAssistantNotifier("http://ha host:8123", "t", "notify", 500));
        IllegalArgumentException bad = assertThrows(IllegalArgumentException.class,
                () -> new HomeAssistantNotifier(url(), "abc\r\nX-Evil: 1", "notify", 500));
        assertFalse(bad.getMessage().contains("abc"), "the token is never echoed");
    }

    @Test
    void notifyPrefixInTheServiceNameIsAccepted() {
        HomeAssistantNotifier notifier = new HomeAssistantNotifier(url(), "t", "notify.mobile_app_pixel", 2000);

        notifier.send(new HomeAssistantNotifier.Notification("t", "m", null));

        assertEquals("/api/services/notify/mobile_app_pixel", path.get());
    }

    @Test
    void describeShowsOnlySchemeHostAndPort() {
        HomeAssistantNotifier notifier = new HomeAssistantNotifier(url() + "/", "secret-token", "mobile_app_x", 500);

        assertEquals("notify.mobile_app_x on " + url(), notifier.describe());
    }
}
