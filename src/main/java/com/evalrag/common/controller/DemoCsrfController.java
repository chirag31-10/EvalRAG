package com.evalrag.common.controller;

import org.springframework.context.annotation.Profile;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@Profile("demo")
@RestController
class DemoCsrfController {

    @GetMapping("/api/v1/csrf")
    CsrfToken csrf(CsrfToken token) {
        return token;
    }
}
