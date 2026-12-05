package com.k2so.watcher.controller;

import com.k2so.watcher.dto.HostForm;
import com.k2so.watcher.dto.ServiceForm;
import com.k2so.watcher.model.HostKind;
import com.k2so.watcher.service.ServiceCatalogService;
import com.k2so.watcher.service.ServiceIconCatalog;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.io.IOException;

/**
 * Admin page for the dashboard services map: hosts, their services, and icons.
 */
@Controller
@RequestMapping("/admin/services")
public class AdminServicesController {

    private static final Logger log = LoggerFactory.getLogger(AdminServicesController.class);
    private static final String REDIRECT = "redirect:/admin/services";

    private final ServiceCatalogService catalog;
    private final ServiceIconCatalog icons;

    public AdminServicesController(ServiceCatalogService catalog, ServiceIconCatalog icons) {
        this.catalog = catalog;
        this.icons = icons;
    }

    @FunctionalInterface
    private interface Action {
        void run() throws IOException;
    }

    @GetMapping
    public String page(Model model) {
        model.addAttribute("hosts", catalog.listHostsForAdmin());
        model.addAttribute("icons", icons.list());
        model.addAttribute("kinds", HostKind.values());
        return "admin/services";
    }

    @PostMapping("/hosts")
    public String createHost(@ModelAttribute HostForm form, RedirectAttributes flash) {
        return act(flash, () -> catalog.createHost(form), "Host added");
    }

    @PostMapping("/hosts/{id}/update")
    public String updateHost(@PathVariable Long id, @ModelAttribute HostForm form, RedirectAttributes flash) {
        return act(flash, () -> catalog.updateHost(id, form), "Host saved");
    }

    @PostMapping("/hosts/{id}/delete")
    public String deleteHost(@PathVariable Long id, RedirectAttributes flash) {
        return act(flash, () -> catalog.deleteHost(id), "Host deleted");
    }

    @PostMapping("/hosts/{id}/move")
    public String moveHost(@PathVariable Long id, @RequestParam int direction, RedirectAttributes flash) {
        return act(flash, () -> catalog.moveHost(id, direction), null);
    }

    @PostMapping("/hosts/{hostId}/services")
    public String createService(@PathVariable Long hostId, @ModelAttribute ServiceForm form, RedirectAttributes flash) {
        return act(flash, () -> catalog.createService(hostId, form), "Service added");
    }

    @PostMapping("/{id}/update")
    public String updateService(@PathVariable Long id, @ModelAttribute ServiceForm form, RedirectAttributes flash) {
        return act(flash, () -> catalog.updateService(id, form), "Service saved");
    }

    @PostMapping("/{id}/delete")
    public String deleteService(@PathVariable Long id, RedirectAttributes flash) {
        return act(flash, () -> catalog.deleteService(id), "Service deleted");
    }

    @PostMapping("/{id}/move")
    public String moveService(@PathVariable Long id, @RequestParam int direction, RedirectAttributes flash) {
        return act(flash, () -> catalog.moveService(id, direction), null);
    }

    @PostMapping("/icons")
    public String uploadIcon(@RequestParam("icon") MultipartFile file, RedirectAttributes flash) {
        return act(flash, () -> {
            String key = icons.store(file);
            flash.addFlashAttribute("success", "Icon uploaded: pick \"" + key.substring(key.indexOf('/') + 1)
                    + "\" in any icon list");
        }, null);
    }

    private String act(RedirectAttributes flash, Action action, String success) {
        try {
            action.run();
            if (success != null) {
                flash.addFlashAttribute("success", success);
            }
        } catch (IllegalArgumentException e) {
            flash.addFlashAttribute("error", e.getMessage());
        } catch (IOException e) {
            log.error("Services admin action failed", e);
            flash.addFlashAttribute("error", "Could not save the file. Check that the icon folder is writable.");
        }
        return REDIRECT;
    }
}
