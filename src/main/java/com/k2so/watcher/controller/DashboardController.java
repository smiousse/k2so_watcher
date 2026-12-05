package com.k2so.watcher.controller;

import com.k2so.watcher.model.Device;
import com.k2so.watcher.model.NetworkScan;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.k2so.watcher.dto.ServiceMapView;
import com.k2so.watcher.service.DeviceService;
import com.k2so.watcher.service.NetworkScannerService;
import com.k2so.watcher.service.ServiceCatalogService;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;

import java.util.List;
import java.util.Optional;

@Controller
public class DashboardController {

    private final DeviceService deviceService;
    private final NetworkScannerService networkScannerService;
    private final ServiceCatalogService serviceCatalogService;
    private final ObjectMapper objectMapper;

    public DashboardController(DeviceService deviceService, NetworkScannerService networkScannerService,
                               ServiceCatalogService serviceCatalogService, ObjectMapper objectMapper) {
        this.deviceService = deviceService;
        this.networkScannerService = networkScannerService;
        this.serviceCatalogService = serviceCatalogService;
        this.objectMapper = objectMapper;
    }

    @GetMapping("/dashboard")
    public String dashboard(Model model) throws JsonProcessingException {
        // Services map (default tab)
        ServiceMapView serviceMap = serviceCatalogService.buildMap();
        model.addAttribute("serviceMap", serviceMap);
        model.addAttribute("serviceMapJson", objectMapper.writeValueAsString(serviceMap));

        // Dashboard stats
        long totalDevices = deviceService.countTotalDevices();
        long onlineDevices = deviceService.countOnlineDevices();
        long unknownDevices = deviceService.countUnknownDevices();

        model.addAttribute("totalDevices", totalDevices);
        model.addAttribute("onlineDevices", onlineDevices);
        model.addAttribute("unknownDevices", unknownDevices);

        // Online devices for display
        List<Device> onlineDeviceList = deviceService.getOnlineDevices();
        model.addAttribute("onlineDeviceList", onlineDeviceList);

        // Unknown/potential intruders
        List<Device> unknownDeviceList = deviceService.getUnknownDevices();
        model.addAttribute("unknownDeviceList", unknownDeviceList);

        // Pinned devices for quick access
        List<Device> pinnedDevices = deviceService.getPinnedDevices();
        model.addAttribute("pinnedDevices", pinnedDevices);

        // Last scan info
        Optional<NetworkScan> lastScan = networkScannerService.getLatestScan();
        lastScan.ifPresent(scan -> model.addAttribute("lastScan", scan));

        // Scan status
        model.addAttribute("scanInProgress", networkScannerService.isScanInProgress());

        return "dashboard";
    }
}
