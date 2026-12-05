package com.k2so.watcher.controller;

import com.k2so.watcher.model.Device;
import com.k2so.watcher.model.DeviceRole;
import com.k2so.watcher.model.LinkType;
import com.k2so.watcher.service.AIIdentificationService;
import com.k2so.watcher.service.DeviceService;
import com.k2so.watcher.service.LangChain4jService;
import com.k2so.watcher.service.NetworkMapService;
import com.k2so.watcher.service.NetworkScannerService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;
import java.util.Optional;

import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(DeviceController.class)
class DeviceControllerTest {

    private static final String HOST = "10.40.30.250:8080";

    @Autowired
    private MockMvc mvc;
    @MockBean
    private DeviceService deviceService;
    @MockBean
    private AIIdentificationService aiIdentificationService;
    @MockBean
    private NetworkScannerService networkScannerService;
    @MockBean
    private LangChain4jService langChain4jService;
    @MockBean
    private NetworkMapService networkMapService;

    private static Device device(long id, String mac, String name) {
        Device d = new Device();
        d.setId(id);
        d.setMacAddress(mac);
        d.setCustomName(name);
        d.setIpAddress("10.40.30." + id);
        return d;
    }

    @Test
    void topologyFormSavesParentRoleAndLink() throws Exception {
        mvc.perform(post("/devices/7/topology").header("Host", HOST)
                        .param("role", "CLIENT").param("parentId", "2").param("linkType", "WIRELESS"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/devices/7"));

        verify(deviceService).updateTopology(7L, DeviceRole.CLIENT, 2L, LinkType.WIRELESS);
    }

    @Test
    void blankTopologyFieldsMeanAutomatic() throws Exception {
        mvc.perform(post("/devices/7/topology").header("Host", HOST)
                        .param("role", "").param("parentId", "").param("linkType", ""))
                .andExpect(status().is3xxRedirection());

        verify(deviceService).updateTopology(eq(7L), isNull(), isNull(), isNull());
    }

    @Test
    void rejectedTopologyShowsTheError() throws Exception {
        doThrow(new IllegalArgumentException("A device cannot be its own parent"))
                .when(deviceService).updateTopology(anyLong(), any(), any(), any());

        mvc.perform(post("/devices/7/topology").header("Host", HOST).param("parentId", "7"))
                .andExpect(status().is3xxRedirection())
                .andExpect(flash().attribute("error", containsString("own parent")));
    }

    @Test
    void detailPageOffersParentChoices() throws Exception {
        Device phone = device(7, "5E:BA:A8:AA:8F:4B", "iPhone");
        when(deviceService.getDeviceById(7L)).thenReturn(Optional.of(phone));
        when(deviceService.getParentCandidates(7L)).thenReturn(List.of(device(3, "68:4A:76:90:16:6D", "eero Kitchen")));
        when(networkMapService.autoParentName(7L)).thenReturn(Optional.of("eero Kitchen"));

        mvc.perform(get("/devices/7").header("Host", HOST))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("action=\"/devices/7/topology\"")))
                .andExpect(content().string(containsString("Automatic (eero Kitchen)")));
    }

    @Test
    void devicesPageHoldsTheFormerDashboardOverview() throws Exception {
        when(deviceService.getAllDevices()).thenReturn(List.of());
        when(deviceService.getUnknownDevices()).thenReturn(List.of(device(57, "2A:7A:35:10:28:8B", null)));

        mvc.perform(get("/devices").header("Host", HOST))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Potential Intruders")))
                .andExpect(content().string(containsString("Start Scan")))
                .andExpect(content().string(containsString("Online Now")));
    }

    @Test
    void unknownRoleValueShowsAnErrorInsteadOfFailing() throws Exception {
        mvc.perform(post("/devices/7/topology").header("Host", HOST).param("role", "BOGUS"))
                .andExpect(status().is3xxRedirection())
                .andExpect(flash().attributeExists("error"));

        verify(deviceService, never()).updateTopology(anyLong(), any(), any(), any());
    }
}
