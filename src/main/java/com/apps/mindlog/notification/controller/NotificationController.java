package com.apps.mindlog.notification.controller;

import com.apps.mindlog.global.security.AccountAccess;
import com.apps.mindlog.notification.service.NotificationService;

import io.swagger.v3.oas.annotations.security.SecurityRequirement;

import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping(path = "/api/notifications", version = "1")
@SecurityRequirement(name = "bearerAuth")
public class NotificationController {
    private final NotificationService service;
    private final AccountAccess accounts;

    public NotificationController(NotificationService service, AccountAccess accounts) {
        this.service = service;
        this.accounts = accounts;
    }

    @GetMapping("/active")
    public NotificationService.Active active() {
        return service.active(accounts.current().id());
    }

    @GetMapping("/unread-status")
    public NotificationService.Unread unread() {
        return service.unread(accounts.current().id());
    }

    @GetMapping
    public ResponseEntity<NotificationService.History> history(
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String type,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(service.history(accounts.current().id(), status, type, page, size));
    }

    @PostMapping("/{id}/exposures")
    public NotificationService.Exposure expose(@PathVariable long id) {
        return service.expose(accounts.current().id(), id);
    }

    @PostMapping("/{id}/dismissal")
    public NotificationService.Dismissal dismiss(@PathVariable long id) {
        return service.dismiss(accounts.current().id(), id);
    }
}
