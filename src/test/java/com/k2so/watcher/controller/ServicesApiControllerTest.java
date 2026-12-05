package com.k2so.watcher.controller;

import com.k2so.watcher.model.ServiceStatus;
import com.k2so.watcher.service.ServiceHealthService;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.Instant;
import java.util.Map;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class ServicesApiControllerTest {

    @Test
    void returnsStatusPerServiceId() throws Exception {
        ServiceHealthService health = mock(ServiceHealthService.class);
        when(health.snapshot()).thenReturn(new ServiceHealthService.Snapshot(Instant.parse("2026-12-05T10:00:00Z"),
                Map.of(3L, ServiceStatus.UP, 4L, ServiceStatus.DOWN)));
        MockMvc mvc = MockMvcBuilders.standaloneSetup(new ServicesApiController(health)).build();

        mvc.perform(get("/api/services/status"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.checkedAt").value("2026-12-05T10:00:00Z"))
                .andExpect(jsonPath("$.statuses.3").value("UP"))
                .andExpect(jsonPath("$.statuses.4").value("DOWN"));
    }
}
