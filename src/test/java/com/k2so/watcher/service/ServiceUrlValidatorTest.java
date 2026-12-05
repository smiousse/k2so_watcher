package com.k2so.watcher.service;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ServiceUrlValidatorTest {

    @ParameterizedTest
    @ValueSource(strings = {"http://10.40.30.243:2283", "https://10.40.30.235:8006",
            "http://10.40.30.250/holohome/", "https://vault.smiousse.net"})
    void acceptsHttpAndHttpsUrls(String url) {
        assertEquals(url, ServiceUrlValidator.requireUrl(url, "URL"));
    }

    @Test
    void trimsSurroundingWhitespace() {
        assertEquals("http://10.0.0.1:80", ServiceUrlValidator.requireUrl("  http://10.0.0.1:80 ", "URL"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"javascript:alert(1)", "ftp://10.0.0.1", "10.0.0.1:8080", "http://", "http:///path",
            "data:text/html,hi", "", "   "})
    void rejectsAnythingElse(String url) {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> ServiceUrlValidator.requireUrl(url, "Local URL"));
        assertEquals(true, e.getMessage().startsWith("Local URL"));
    }

    @Test
    void rejectsUrlsLongerThanTheColumn() {
        String url = "http://10.0.0.1/" + "a".repeat(500);
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> ServiceUrlValidator.requireUrl(url, "Local URL"));
        assertEquals("Local URL must be 500 characters or fewer", e.getMessage());
    }

    @Test
    void optionalUrlTreatsBlankAsAbsent() {
        assertNull(ServiceUrlValidator.optionalUrl("  ", "Public URL"));
        assertNull(ServiceUrlValidator.optionalUrl(null, "Public URL"));
    }

    @Test
    void optionalUrlStillRejectsBadSchemes() {
        assertThrows(IllegalArgumentException.class,
                () -> ServiceUrlValidator.optionalUrl("javascript:alert(1)", "Public URL"));
    }

    @Test
    void portDefaultsFromScheme() {
        assertEquals(443, ServiceUrlValidator.port("https://vault.smiousse.net"));
        assertEquals(80, ServiceUrlValidator.port("http://10.40.30.250/holohome/"));
        assertEquals(8006, ServiceUrlValidator.port("https://10.40.30.235:8006"));
    }
}
