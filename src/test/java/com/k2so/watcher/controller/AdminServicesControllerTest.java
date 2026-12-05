package com.k2so.watcher.controller;

import com.k2so.watcher.dto.ServiceForm;
import com.k2so.watcher.model.HostedService;
import com.k2so.watcher.model.ServiceHost;
import com.k2so.watcher.service.ServiceCatalogService;
import com.k2so.watcher.service.ServiceIconCatalog;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(AdminServicesController.class)
class AdminServicesControllerTest {

    private static final String HOST = "10.40.30.250:8080";

    @Autowired
    private MockMvc mvc;

    @MockBean
    private ServiceCatalogService catalog;

    @MockBean
    private ServiceIconCatalog icons;

    @Test
    void pageListsHostsAndServices() throws Exception {
        ServiceHost host = new ServiceHost("Docker host", "10.40.30.243", "DOCKER", "builtin/docker.svg", 0);
        host.setId(1L);
        HostedService svc = host.addService(new HostedService("Immich", "http://10.40.30.243:2283",
                null, "builtin/immich.svg", 0));
        svc.setId(7L);
        when(catalog.listHostsForAdmin()).thenReturn(List.of(host));
        when(icons.list()).thenReturn(List.of(new ServiceIconCatalog.IconOption("builtin/immich.svg",
                "/icons/builtin/immich.svg", "immich")));

        mvc.perform(get("/admin/services").header("Host", HOST))
                .andExpect(status().isOk())
                .andExpect(view().name("admin/services"))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("http://10.40.30.243:2283")));
    }

    @Test
    void tickedCheckboxKeepsServiceShown() throws Exception {
        mvc.perform(post("/admin/services/7/update").header("Host", HOST).param("name", "Immich").param("url", "http://x:1")
                        .param("iconKey", "builtin/immich.svg").param("enabled", "true", "false"))
                .andExpect(redirectedUrl("/admin/services"));

        ArgumentCaptor<ServiceForm> form = ArgumentCaptor.forClass(ServiceForm.class);
        verify(catalog).updateService(eq(7L), form.capture());
        assertTrue(form.getValue().isEnabled());
    }

    @Test
    void untickedCheckboxHidesService() throws Exception {
        mvc.perform(post("/admin/services/7/update").header("Host", HOST).param("name", "Immich").param("url", "http://x:1")
                        .param("iconKey", "builtin/immich.svg").param("enabled", "false"))
                .andExpect(redirectedUrl("/admin/services"));

        ArgumentCaptor<ServiceForm> form = ArgumentCaptor.forClass(ServiceForm.class);
        verify(catalog).updateService(eq(7L), form.capture());
        assertFalse(form.getValue().isEnabled());
    }

    @Test
    void validationErrorIsShownAsFlashMessage() throws Exception {
        when(catalog.createService(eq(1L), any())).thenThrow(new IllegalArgumentException("Local URL is required"));

        mvc.perform(post("/admin/services/hosts/1/services").header("Host", HOST).param("name", "X"))
                .andExpect(redirectedUrl("/admin/services"))
                .andExpect(flash().attribute("error", "Local URL is required"));
    }

    @Test
    void crossOriginPostIsRejected() throws Exception {
        mvc.perform(post("/admin/services/hosts/1/delete").header("Host", HOST).header("Origin", "http://evil.example"))
                .andExpect(status().isForbidden());
        verifyNoInteractions(catalog);
    }
}
