package com.k2so.watcher.service;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;


/** Imports data/network_inventory.json once, and recognises listed devices that appear later. */
@Component
public class InventoryImportRunner implements ApplicationRunner {

    private final InventoryImportService importService;

    public InventoryImportRunner(InventoryImportService importService) {
        this.importService = importService;
    }

    /** Imports once, then at every start claims listed devices that appeared since. */
    @Override
    public void run(ApplicationArguments args) {
        importService.importOnce(importService.inventoryFile());
        importService.applyToUnclaimed();
    }

    /** Daily too, so edits to the inventory file apply without a restart. */
    @Scheduled(cron = "${k2so.inventory.claim-cron:0 40 3 * * *}")
    public void daily() {
        importService.applyToUnclaimed();
    }
}
