package com.k2so.watcher.controller;

import com.k2so.watcher.dto.ServiceMapView;
import com.k2so.watcher.service.DeviceService;
import com.k2so.watcher.service.NetworkScannerService;
import com.k2so.watcher.service.ServiceCatalogService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(DashboardController.class)
class DashboardControllerTest {

    @Autowired
    private MockMvc mvc;

    @MockBean
    private DeviceService deviceService;
    @MockBean
    private NetworkScannerService networkScannerService;
    @MockBean
    private ServiceCatalogService serviceCatalogService;

    private static ServiceMapView map(String serviceName) {
        ServiceMapView.Service svc = new ServiceMapView.Service(5, serviceName, "http://10.40.30.243:9090",
                "https://splitfriend.smiousse.net", "/icons/builtin/splitfriend.png", "UP");
        ServiceMapView.Host host = new ServiceMapView.Host(1, "Docker host", "10.40.30.243", "DOCKER",
                "Docker host", "/icons/builtin/docker.svg", List.of(svc));
        return new ServiceMapView(List.of(host), 1, 1);
    }

    @Test
    void rendersServicesMapDataAndDevicesTab() throws Exception {
        when(serviceCatalogService.buildMap()).thenReturn(map("Split Friend"));

        mvc.perform(get("/dashboard").header("Host", "10.40.30.250:8080"))
                .andExpect(status().isOk())
                .andExpect(model().attributeExists("serviceMapJson", "totalDevices", "onlineDeviceList"))
                .andExpect(content().string(containsString("id=\"services-map\"")))
                .andExpect(content().string(containsString("splitfriend.smiousse.net")))
                .andExpect(content().string(containsString("id=\"panel-devices\"")))
                .andExpect(content().string(containsString("also on the internet")));
    }

    @Test
    void mapJsonIsEscapedInsideTheAttribute() throws Exception {
        when(serviceCatalogService.buildMap()).thenReturn(map("\"><script>alert(1)</script>"));

        mvc.perform(get("/dashboard").header("Host", "10.40.30.250:8080"))
                .andExpect(status().isOk())
                .andExpect(content().string(not(containsString("<script>alert(1)</script>"))));
    }

    @Test
    void emptyCatalogInvitesToAddServices() throws Exception {
        when(serviceCatalogService.buildMap()).thenReturn(new ServiceMapView(List.of(), 0, 0));

        mvc.perform(get("/dashboard").header("Host", "10.40.30.250:8080"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Add services")))
                .andExpect(content().string(not(containsString("id=\"services-map\""))));
    }
}
