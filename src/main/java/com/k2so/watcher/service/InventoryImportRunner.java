package com.k2so.watcher.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

import java.nio.file.Path;

/** Imports data/network_inventory.json once, at the first start where the file is present. */
@Component
public class InventoryImportRunner implements ApplicationRunner {

    private final InventoryImportService importService;
    private final Path inventoryFile;

    public InventoryImportRunner(InventoryImportService importService,
                                 @Value("${k2so.inventory.path:./data/network_inventory.json}") String inventoryFile) {
        this.importService = importService;
        this.inventoryFile = Path.of(inventoryFile);
    }

    @Override
    public void run(ApplicationArguments args) {
        importService.importOnce(inventoryFile);
    }
}
