package com.k2so.watcher.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.web.MockMultipartFile;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class ServiceIconCatalogTest {

    private static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1a, '\n', 0, 0};
    private static final byte[] SVG = "<?xml version=\"1.0\"?><svg xmlns=\"http://www.w3.org/2000/svg\"/>"
            .getBytes(StandardCharsets.UTF_8);

    @TempDir
    Path dir;

    private ServiceIconCatalog catalog;

    @BeforeEach
    void setUp() {
        catalog = new ServiceIconCatalog(dir.toString());
    }

    @Test
    void listsBuiltinIconsFromClasspath() {
        assertTrue(catalog.exists("builtin/immich.svg"));
        assertTrue(catalog.list().stream().anyMatch(i -> i.key().equals("builtin/splitfriend.png")));
    }

    @Test
    void builtinIconUrlPointsAtStaticPath() {
        assertEquals("/icons/builtin/immich.svg", catalog.url("builtin/immich.svg"));
    }

    @Test
    void unknownKeyFallsBackToDefaultIcon() {
        assertFalse(catalog.exists("builtin/nope.svg"));
        assertEquals("/icons/builtin/" + ServiceIconCatalog.FALLBACK_FILE, catalog.url("builtin/nope.svg"));
        assertEquals("/icons/builtin/" + ServiceIconCatalog.FALLBACK_FILE, catalog.url(null));
    }

    @Test
    void storesPngWithCleanedName() throws Exception {
        String key = catalog.store(new MockMultipartFile("icon", "My App!.PNG", "image/png", PNG));

        assertEquals("custom/my-app.png", key);
        assertTrue(Files.exists(dir.resolve("my-app.png")));
        assertTrue(catalog.exists(key));
        assertEquals("/icons/custom/my-app.png", catalog.url(key));
    }

    @Test
    void doesNotOverwriteExistingUpload() throws Exception {
        catalog.store(new MockMultipartFile("icon", "app.png", "image/png", PNG));
        String second = catalog.store(new MockMultipartFile("icon", "app.png", "image/png", PNG));

        assertEquals("custom/app-2.png", second);
    }

    @Test
    void acceptsSvg() throws Exception {
        assertEquals("custom/logo.svg", catalog.store(new MockMultipartFile("icon", "logo.svg", "image/svg+xml", SVG)));
    }

    @Test
    void acceptsSvgWithLongProlog() throws Exception {
        byte[] svg = ("<?xml version=\"1.0\"?><!-- " + "x".repeat(4000) + " --><svg xmlns=\"http://www.w3.org/2000/svg\"/>")
                .getBytes(StandardCharsets.UTF_8);
        assertEquals("custom/inkscape.svg", catalog.store(new MockMultipartFile("icon", "inkscape.svg", "image/svg+xml", svg)));
    }

    @Test
    void rejectsUnsupportedExtension() {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> catalog.store(new MockMultipartFile("icon", "evil.html", "text/html", SVG)));
        assertTrue(e.getMessage().contains("PNG, SVG, ICO or WEBP"));
    }

    @Test
    void rejectsContentThatDoesNotMatchExtension() {
        assertThrows(IllegalArgumentException.class,
                () -> catalog.store(new MockMultipartFile("icon", "fake.png", "image/png", SVG)));
    }

    @Test
    void rejectsOversizedFile() {
        byte[] big = new byte[ServiceIconCatalog.MAX_BYTES + 1];
        System.arraycopy(PNG, 0, big, 0, PNG.length);
        assertThrows(IllegalArgumentException.class,
                () -> catalog.store(new MockMultipartFile("icon", "big.png", "image/png", big)));
    }

    @Test
    void rejectsEmptyFile() {
        assertThrows(IllegalArgumentException.class,
                () -> catalog.store(new MockMultipartFile("icon", "a.png", "image/png", new byte[0])));
    }

    @Test
    void loadRefusesPathTraversal() throws Exception {
        Files.writeString(dir.getParent().resolve("secret.png"), "x");
        assertTrue(catalog.loadCustom("../secret.png").isEmpty());
        assertTrue(catalog.loadCustom("..%2Fsecret.png").isEmpty());
    }

    @Test
    void loadReturnsStoredFile() throws Exception {
        catalog.store(new MockMultipartFile("icon", "ok.png", "image/png", PNG));
        assertTrue(catalog.loadCustom("ok.png").isPresent());
    }
}
