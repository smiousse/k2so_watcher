package com.k2so.watcher.controller;

import com.k2so.watcher.service.ServiceIconCatalog;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.MediaTypeFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

import java.time.Duration;

/**
 * Serves icons uploaded from the admin page. Responses carry a sandboxing CSP and
 * {@code nosniff}, so an uploaded SVG opened directly in the browser cannot run script.
 */
@RestController
public class ServiceIconController {

    private final ServiceIconCatalog iconCatalog;

    public ServiceIconController(ServiceIconCatalog iconCatalog) {
        this.iconCatalog = iconCatalog;
    }

    @GetMapping("/icons/custom/{fileName}")
    public ResponseEntity<Resource> customIcon(@PathVariable String fileName) {
        return iconCatalog.loadCustom(fileName)
                .<ResponseEntity<Resource>>map(path -> {
                    Resource resource = new FileSystemResource(path);
                    MediaType type = fileName.endsWith(".ico")
                            ? MediaType.parseMediaType("image/x-icon")
                            : MediaTypeFactory.getMediaType(resource).orElse(MediaType.APPLICATION_OCTET_STREAM);
                    return ResponseEntity.ok()
                            .contentType(type)
                            .header("Content-Security-Policy", "default-src 'none'; style-src 'unsafe-inline'; sandbox")
                            .header("X-Content-Type-Options", "nosniff")
                            .cacheControl(CacheControl.maxAge(Duration.ofDays(1)))
                            .body(resource);
                })
                .orElseGet(() -> ResponseEntity.notFound().build());
    }
}
