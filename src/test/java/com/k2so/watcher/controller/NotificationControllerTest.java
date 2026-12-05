package com.k2so.watcher.controller;

import com.k2so.watcher.service.HomeAssistantNotifier;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.test.web.servlet.MockMvc;

import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(NotificationController.class)
class NotificationControllerTest {

    @Autowired
    private MockMvc mvc;
    @MockBean
    private HomeAssistantNotifier notifier;

    @Test
    void testNotificationReportsSuccess() throws Exception {
        when(notifier.isConfigured()).thenReturn(true);
        when(notifier.send(any())).thenReturn(new HomeAssistantNotifier.Result(true, "Sent to notify.mobile_app_pixel"));

        mvc.perform(post("/admin/notifications/test").header("Host", "10.40.30.250:8080"))
                .andExpect(redirectedUrl("/admin/settings"))
                .andExpect(flash().attribute("success", containsString("Sent")));
    }

    @Test
    void testNotificationReportsFailure() throws Exception {
        when(notifier.isConfigured()).thenReturn(true);
        when(notifier.send(any())).thenReturn(new HomeAssistantNotifier.Result(false, "Home Assistant answered 401"));

        mvc.perform(post("/admin/notifications/test").header("Host", "10.40.30.250:8080"))
                .andExpect(flash().attribute("error", containsString("401")));
    }

    @Test
    void notConfiguredExplainsWhatToSet() throws Exception {
        when(notifier.isConfigured()).thenReturn(false);

        mvc.perform(post("/admin/notifications/test").header("Host", "10.40.30.250:8080"))
                .andExpect(flash().attribute("error", containsString("HA_URL")));
    }
}
