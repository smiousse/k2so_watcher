package com.k2so.watcher.controller;

import com.k2so.watcher.model.Device;
import com.k2so.watcher.service.DeviceService;
import com.k2so.watcher.service.NetworkScannerService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;

import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(ApiController.class)
class ApiControllerTest {

    @Autowired
    private MockMvc mvc;
    @MockBean
    private DeviceService deviceService;
    @MockBean
    private NetworkScannerService networkScannerService;

    @Test
    void deviceWithServiceLinksSerializesWithoutLoopingBackToTheDevice() throws Exception {
        Device device = new Device();
        device.setId(150L);
        device.setMacAddress("70:C9:12:B1:6B:61");
        device.setIpAddress("10.40.30.250");
        device.addServiceUrl(new com.k2so.watcher.model.DeviceServiceUrl(null, "K2SO", ":8080"));
        when(deviceService.getAllDevices()).thenReturn(List.of(device));

        mvc.perform(get("/api/devices").header("Host", "10.40.30.250:8080"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].serviceUrls[0].alias").value("K2SO"))
                .andExpect(jsonPath("$[0].serviceUrls[0].fullUrl").value("http://10.40.30.250:8080"))
                .andExpect(jsonPath("$[0].serviceUrls[0].device").doesNotExist());
    }
}
