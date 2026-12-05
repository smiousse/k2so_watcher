package com.k2so.watcher.controller;

import com.k2so.watcher.service.ServiceIconCatalog;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.servlet.support.RequestContextUtils;

/**
 * Multipart limits are enforced before any controller is chosen, so a too-large
 * icon upload is turned into a form message here instead of an error page.
 */
@ControllerAdvice
public class UploadLimitAdvice {

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public String uploadTooLarge(MaxUploadSizeExceededException e, HttpServletRequest request) throws Exception {
        if (!request.getRequestURI().startsWith("/admin/services")) {
            throw e;
        }
        RequestContextUtils.getOutputFlashMap(request).put("error",
                "Icon is too large: the limit is " + (ServiceIconCatalog.MAX_BYTES / 1024) + " KB");
        RequestContextUtils.saveOutputFlashMap("/admin/services", request, null);
        return "redirect:/admin/services";
    }
}
