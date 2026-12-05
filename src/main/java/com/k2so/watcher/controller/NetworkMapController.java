package com.k2so.watcher.controller;

import com.k2so.watcher.dto.NetworkMapView;
import com.k2so.watcher.service.NetworkMapService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** Live data for the dashboard network map. */
@RestController
public class NetworkMapController {

    private final NetworkMapService networkMapService;

    public NetworkMapController(NetworkMapService networkMapService) {
        this.networkMapService = networkMapService;
    }

    @GetMapping("/api/network/map")
    public NetworkMapView map() {
        return networkMapService.buildMap();
    }
}
