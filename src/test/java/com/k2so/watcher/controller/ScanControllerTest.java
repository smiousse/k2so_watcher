package com.k2so.watcher.controller;

import com.k2so.watcher.service.NetworkScannerService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.Optional;

import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(ScanController.class)
class ScanControllerTest {

    @Autowired
    private MockMvc mvc;
    @MockBean
    private NetworkScannerService networkScannerService;

    @Test
    void prunedQuickScanLinkGoesBackToTheScanListWithAMessage() throws Exception {
        when(networkScannerService.getScanById(999L)).thenReturn(Optional.empty());

        mvc.perform(get("/scan/999").header("Host", "10.40.30.250:8080"))
                .andExpect(redirectedUrl("/scan"))
                .andExpect(flash().attributeExists("error"));
    }
}
