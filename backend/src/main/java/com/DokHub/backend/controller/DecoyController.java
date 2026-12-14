package com.DokHub.backend.controller;

import com.DokHub.backend.security.SecurityEvent;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class DecoyController {

    // A probe is a signal, not proof of abuse. Never authenticate or block visitors here.
    @RequestMapping(path = "/api/admin/login", method = {RequestMethod.GET, RequestMethod.POST})
    public ResponseEntity<Void> probe() {
        SecurityEvent.DECOY_ACCESS.warn();
        return ResponseEntity.status(404).cacheControl(CacheControl.noStore()).build();
    }
}
