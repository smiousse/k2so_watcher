package com.k2so.watcher.controller;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.k2so.watcher.dto.NetworkMapView;
import com.k2so.watcher.dto.ServiceMapView;
import com.k2so.watcher.service.NetworkMapService;
import com.k2so.watcher.service.NetworkScannerService;
import com.k2so.watcher.service.ServiceCatalogService;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;

/** Dashboard: services map and network map, each drawn as a constellation or a topology. */
@Controller
public class DashboardController {

    private final NetworkScannerService networkScannerService;
    private final ServiceCatalogService serviceCatalogService;
    private final NetworkMapService networkMapService;
    private final ObjectMapper objectMapper;

    public DashboardController(NetworkScannerService networkScannerService, ServiceCatalogService serviceCatalogService,
                               NetworkMapService networkMapService, ObjectMapper objectMapper) {
        this.networkScannerService = networkScannerService;
        this.serviceCatalogService = serviceCatalogService;
        this.networkMapService = networkMapService;
        this.objectMapper = objectMapper;
    }

    @GetMapping("/dashboard")
    public String dashboard(Model model) throws JsonProcessingException {
        ServiceMapView serviceMap = serviceCatalogService.buildMap();
        model.addAttribute("serviceMap", serviceMap);
        model.addAttribute("serviceMapJson", objectMapper.writeValueAsString(serviceMap));

        NetworkMapView networkMap = networkMapService.buildMap();
        model.addAttribute("networkMap", networkMap);
        model.addAttribute("networkMapJson", objectMapper.writeValueAsString(networkMap));

        model.addAttribute("scanInProgress", networkScannerService.isScanInProgress());
        return "dashboard";
    }
}
