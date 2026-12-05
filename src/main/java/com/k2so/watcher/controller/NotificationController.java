package com.k2so.watcher.controller;

import com.k2so.watcher.service.HomeAssistantNotifier;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/** "Send test notification" on the settings page. */
@Controller
public class NotificationController {

    private final HomeAssistantNotifier notifier;

    public NotificationController(HomeAssistantNotifier notifier) {
        this.notifier = notifier;
    }

    @PostMapping("/admin/notifications/test")
    public String sendTest(RedirectAttributes redirectAttributes) {
        if (!notifier.isConfigured()) {
            redirectAttributes.addFlashAttribute("error",
                    "Home Assistant notifications are off: set HA_URL, HA_TOKEN and HA_NOTIFY_SERVICE in the stack environment");
            return "redirect:/admin/settings";
        }
        HomeAssistantNotifier.Result result = notifier.send(new HomeAssistantNotifier.Notification(
                "K2SO: test notification", "Device alerts from K2SO Watcher will arrive here.", null));
        redirectAttributes.addFlashAttribute(result.ok() ? "success" : "error",
                result.ok() ? "Test notification: " + result.message() : "Test notification failed: " + result.message());
        return "redirect:/admin/settings";
    }
}
