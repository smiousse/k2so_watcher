package com.k2so.watcher.controller;

import com.k2so.watcher.service.ServiceHealthService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

/** Live status of the services shown on the dashboard map, polled by the page. */
@RestController
@RequestMapping("/api/services")
public class ServicesApiController {

    private final ServiceHealthService healthService;

    public ServicesApiController(ServiceHealthService healthService) {
        this.healthService = healthService;
    }

    @GetMapping("/status")
    public Map<String, Object> status() {
        ServiceHealthService.Snapshot snapshot = healthService.snapshot();
        Map<String, String> statuses = new LinkedHashMap<>();
        snapshot.statuses().forEach((id, status) -> statuses.put(String.valueOf(id), status.name()));
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("checkedAt", snapshot.checkedAt() == null ? null : snapshot.checkedAt().toString());
        body.put("statuses", statuses);
        return body;
    }
}
