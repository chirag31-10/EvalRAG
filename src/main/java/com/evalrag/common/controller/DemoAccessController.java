package com.evalrag.common.controller;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.core.io.Resource;
import org.springframework.http.MediaType;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.util.HtmlUtils;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

@Profile("demo")
@RestController
public class DemoAccessController {

    private final String signInPage;
    private final String signOutPage;

    DemoAccessController(@Value("classpath:/demo/sign-in.html") Resource signIn,
                         @Value("classpath:/demo/sign-out.html") Resource signOut) throws IOException {
        signInPage = signIn.getContentAsString(StandardCharsets.UTF_8);
        signOutPage = signOut.getContentAsString(StandardCharsets.UTF_8);
    }

    @GetMapping(value = "/login", produces = MediaType.TEXT_HTML_VALUE)
    String signIn(CsrfToken csrf,
                  @RequestParam(name = "error", required = false) String error) {
        return withCsrf(signInPage, csrf)
                .replace("{{HIDE_ERROR}}", error == null ? "hidden" : "");
    }

    @GetMapping(value = "/logout", produces = MediaType.TEXT_HTML_VALUE)
    String signOut(CsrfToken csrf) {
        return withCsrf(signOutPage, csrf);
    }

    private static String withCsrf(String template, CsrfToken csrf) {
        return template
                .replace("{{CSRF_PARAMETER}}", HtmlUtils.htmlEscape(csrf.getParameterName()))
                .replace("{{CSRF_TOKEN}}", HtmlUtils.htmlEscape(csrf.getToken()));
    }
}
