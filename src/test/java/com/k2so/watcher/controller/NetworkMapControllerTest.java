package com.k2so.watcher.controller;

import com.k2so.watcher.dto.NetworkMapView;
import com.k2so.watcher.service.NetworkMapService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;

import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(NetworkMapController.class)
class NetworkMapControllerTest {

    @Autowired
    private MockMvc mvc;
    @MockBean
    private NetworkMapService networkMapService;

    @Test
    void returnsNodesVlansAndEntryPoints() throws Exception {
        NetworkMapView.Node router = new NetworkMapView.Node(1, "ER7206", "10.40.30.130", "30:DE:4B:F7:E5:58",
                "TP-Link Limited", "ROUTER", "Router", "ROUTER", null, false, null, "IoT", true, true, false,
                "2026-12-05T11:35");
        when(networkMapService.buildMap()).thenReturn(new NetworkMapView(List.of(router),
                List.of(new NetworkMapView.Vlan("IoT", 50, "10.40.30.128/25")),
                new NetworkMapView.Vpn("WireGuard", List.of("10.10.10.2")),
                new NetworkMapView.Summary(1, 1, 0)));

        mvc.perform(get("/api/network/map").header("Host", "10.40.30.250:8080"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.nodes[0].role").value("ROUTER"))
                .andExpect(jsonPath("$.nodes[0].parentId").isEmpty())
                .andExpect(jsonPath("$.vlans[0].id").value(50))
                .andExpect(jsonPath("$.vpn.peers[0]").value("10.10.10.2"))
                .andExpect(jsonPath("$.summary.online").value(1));
    }
}
