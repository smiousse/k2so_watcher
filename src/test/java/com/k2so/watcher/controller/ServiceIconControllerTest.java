package com.k2so.watcher.controller;

import com.k2so.watcher.service.ServiceIconCatalog;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class ServiceIconControllerTest {

    @TempDir
    Path dir;

    private MockMvc mvc;

    @BeforeEach
    void setUp() throws Exception {
        Files.writeString(dir.resolve("logo.svg"), "<svg xmlns=\"http://www.w3.org/2000/svg\"><script>alert(1)</script></svg>");
        mvc = MockMvcBuilders.standaloneSetup(new ServiceIconController(new ServiceIconCatalog(dir.toString()))).build();
    }

    @Test
    void servesUploadedSvgSandboxed() throws Exception {
        mvc.perform(get("/icons/custom/logo.svg"))
                .andExpect(status().isOk())
                .andExpect(content().contentType("image/svg+xml"))
                .andExpect(header().string("Content-Security-Policy", containsString("sandbox")))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"));
    }

    @Test
    void unknownFileIs404() throws Exception {
        mvc.perform(get("/icons/custom/missing.svg")).andExpect(status().isNotFound());
    }

    @Test
    void unsafeNameIs404() throws Exception {
        mvc.perform(get("/icons/custom/Logo.SVG")).andExpect(status().isNotFound());
    }
}
