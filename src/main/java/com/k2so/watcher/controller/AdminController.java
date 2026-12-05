package com.k2so.watcher.controller;

import com.k2so.watcher.model.AppSettings;
import com.k2so.watcher.service.AppSettingsService;
import com.k2so.watcher.service.BackupService;
import com.k2so.watcher.service.HomeAssistantNotifier;
import com.k2so.watcher.service.SambaBackupService;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;

@Controller
@RequestMapping("/admin")
public class AdminController {

    private final AppSettingsService appSettingsService;
    private final BackupService backupService;
    private final SambaBackupService sambaBackupService;
    private final HomeAssistantNotifier homeAssistantNotifier;

    public AdminController(AppSettingsService appSettingsService,
                          BackupService backupService, SambaBackupService sambaBackupService,
                          HomeAssistantNotifier homeAssistantNotifier) {
        this.appSettingsService = appSettingsService;
        this.backupService = backupService;
        this.sambaBackupService = sambaBackupService;
        this.homeAssistantNotifier = homeAssistantNotifier;
    }

    @GetMapping("/settings")
    public String settings(Model model) {
        List<AppSettings> settings = appSettingsService.getAllSettings();
        model.addAttribute("settings", settings);
        model.addAttribute("backups", backupService.listBackups());
        model.addAttribute("javaVersion", System.getProperty("java.version"));
        model.addAttribute("osInfo", System.getProperty("os.name") + " " + System.getProperty("os.version"));
        model.addAttribute("haConfigured", homeAssistantNotifier.isConfigured());
        model.addAttribute("haTarget", homeAssistantNotifier.describe());

        // Samba backup settings
        model.addAttribute("sambaEnabled", "true".equalsIgnoreCase(
                appSettingsService.getSettingValue("backup.samba.enabled", "false")));
        model.addAttribute("sambaHost", appSettingsService.getSettingValue("backup.samba.host", ""));
        model.addAttribute("sambaShare", appSettingsService.getSettingValue("backup.samba.share", ""));
        model.addAttribute("sambaPath", appSettingsService.getSettingValue("backup.samba.path", ""));
        model.addAttribute("sambaDomain", appSettingsService.getSettingValue("backup.samba.domain", ""));
        model.addAttribute("sambaUsername", appSettingsService.getSettingValue("backup.samba.username", ""));
        model.addAttribute("sambaPassword", appSettingsService.getSettingValue("backup.samba.password", ""));

        return "admin/settings";
    }

    @PostMapping("/settings/update")
    public String updateSettings(@RequestParam("key") String key,
                                @RequestParam("value") String value,
                                RedirectAttributes redirectAttributes) {
        try {
            appSettingsService.updateSetting(key, value);
            redirectAttributes.addFlashAttribute("success", "Setting updated successfully");
        } catch (Exception e) {
            redirectAttributes.addFlashAttribute("error", "Error updating setting: " + e.getMessage());
        }
        return "redirect:/admin/settings";
    }

    // Backup endpoints

    @PostMapping("/backup/create")
    public ResponseEntity<byte[]> createBackup() {
        try {
            byte[] backupData = backupService.createBackupForDownload();
            String filename = "k2so_backup_" + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss")) + ".zip";

            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.APPLICATION_OCTET_STREAM);
            headers.setContentDispositionFormData("attachment", filename);
            headers.setContentLength(backupData.length);

            return ResponseEntity.ok()
                    .headers(headers)
                    .body(backupData);
        } catch (Exception e) {
            return ResponseEntity.internalServerError().build();
        }
    }

    @GetMapping("/backup/download/{filename}")
    public ResponseEntity<byte[]> downloadBackup(@PathVariable String filename) {
        try {
            byte[] backupData = backupService.downloadBackup(filename);

            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.APPLICATION_OCTET_STREAM);
            headers.setContentDispositionFormData("attachment", filename);
            headers.setContentLength(backupData.length);

            return ResponseEntity.ok()
                    .headers(headers)
                    .body(backupData);
        } catch (Exception e) {
            return ResponseEntity.notFound().build();
        }
    }

    @PostMapping("/backup/restore")
    public String restoreBackup(@RequestParam("backupFile") MultipartFile backupFile,
                               RedirectAttributes redirectAttributes) {
        if (backupFile.isEmpty()) {
            redirectAttributes.addFlashAttribute("error", "Please select a backup file to restore");
            return "redirect:/admin/settings";
        }

        if (!backupFile.getOriginalFilename().endsWith(".zip")) {
            redirectAttributes.addFlashAttribute("error", "Invalid backup file format. Please upload a .zip file");
            return "redirect:/admin/settings";
        }

        try {
            backupService.restoreFromBackup(backupFile.getInputStream());
            redirectAttributes.addFlashAttribute("success", "Database restored successfully.");
            return "redirect:/admin/settings";
        } catch (Exception e) {
            redirectAttributes.addFlashAttribute("error", "Error restoring backup: " + e.getMessage());
            return "redirect:/admin/settings";
        }
    }

    @PostMapping("/backup/delete/{filename}")
    public String deleteBackup(@PathVariable String filename, RedirectAttributes redirectAttributes) {
        try {
            if (backupService.deleteBackup(filename)) {
                redirectAttributes.addFlashAttribute("success", "Backup deleted successfully");
            } else {
                redirectAttributes.addFlashAttribute("error", "Error deleting backup");
            }
        } catch (Exception e) {
            redirectAttributes.addFlashAttribute("error", "Error deleting backup: " + e.getMessage());
        }
        return "redirect:/admin/settings";
    }

    // Samba backup settings endpoints

    @PostMapping("/settings/samba")
    public String updateSambaSettings(@RequestParam(value = "enabled", defaultValue = "false") boolean enabled,
                                      @RequestParam(value = "host", defaultValue = "") String host,
                                      @RequestParam(value = "share", defaultValue = "") String share,
                                      @RequestParam(value = "path", defaultValue = "") String path,
                                      @RequestParam(value = "domain", defaultValue = "") String domain,
                                      @RequestParam(value = "username", defaultValue = "") String username,
                                      @RequestParam(value = "password", defaultValue = "") String password,
                                      RedirectAttributes redirectAttributes) {
        try {
            appSettingsService.createOrUpdateSetting("backup.samba.enabled", String.valueOf(enabled),
                    "Enable backup to Samba/SMB share");
            appSettingsService.createOrUpdateSetting("backup.samba.host", host,
                    "Samba server hostname or IP");
            appSettingsService.createOrUpdateSetting("backup.samba.share", share,
                    "Samba share name");
            appSettingsService.createOrUpdateSetting("backup.samba.path", path,
                    "Path within the share (e.g., /backups/k2so)");
            appSettingsService.createOrUpdateSetting("backup.samba.domain", domain,
                    "Samba domain (optional)");
            appSettingsService.createOrUpdateSetting("backup.samba.username", username,
                    "Samba username");
            appSettingsService.createOrUpdateSetting("backup.samba.password", password,
                    "Samba password");

            redirectAttributes.addFlashAttribute("success", "Samba settings saved successfully");
        } catch (Exception e) {
            redirectAttributes.addFlashAttribute("error", "Error saving Samba settings: " + e.getMessage());
        }
        return "redirect:/admin/settings";
    }

    @PostMapping("/settings/samba/test")
    @ResponseBody
    public ResponseEntity<Map<String, Object>> testSambaConnection(
            @RequestParam(value = "host", defaultValue = "") String host,
            @RequestParam(value = "share", defaultValue = "") String share,
            @RequestParam(value = "path", defaultValue = "") String path,
            @RequestParam(value = "domain", defaultValue = "") String domain,
            @RequestParam(value = "username", defaultValue = "") String username,
            @RequestParam(value = "password", defaultValue = "") String password) {

        // Temporarily update settings for testing
        appSettingsService.createOrUpdateSetting("backup.samba.host", host, "Samba server hostname or IP");
        appSettingsService.createOrUpdateSetting("backup.samba.share", share, "Samba share name");
        appSettingsService.createOrUpdateSetting("backup.samba.path", path, "Path within the share");
        appSettingsService.createOrUpdateSetting("backup.samba.domain", domain, "Samba domain (optional)");
        appSettingsService.createOrUpdateSetting("backup.samba.username", username, "Samba username");
        appSettingsService.createOrUpdateSetting("backup.samba.password", password, "Samba password");

        String result = sambaBackupService.testConnection();
        boolean success = "Connection successful".equals(result);

        return ResponseEntity.ok(Map.of(
                "success", success,
                "message", result
        ));
    }
}
