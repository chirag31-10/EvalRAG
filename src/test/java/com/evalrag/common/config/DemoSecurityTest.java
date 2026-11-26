package com.evalrag.common.config;

import com.evalrag.common.controller.DemoAccessController;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest({DemoAccessController.class, DemoSecurityTest.ProbeController.class})
@Import(DemoSecurityConfig.class)
@ActiveProfiles("demo")
@TestPropertySource(properties = "evalrag.demo.password=test-only-not-a-real-password")
class DemoSecurityTest {

    @Autowired
    private MockMvc mvc;

    @Test
    void anonymousDashboardRequestsRedirectToLogin() throws Exception {
        mvc.perform(get("/").accept(MediaType.ALL))
                .andExpect(status().isFound())
                .andExpect(redirectedUrl("http://localhost/login"));
    }

    @Test
    void publicOverviewIncludesTheBenchmarkAndACsrfToken() throws Exception {
        mvc.perform(get("/login"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("name=\"_csrf\"")))
                .andExpect(content().string(containsString("OWASP retrieval benchmark")))
                .andExpect(content().string(containsString("/overview/dashboard-preview.jpg")));
    }

    @Test
    void onlyOverviewAssetsArePublic() throws Exception {
        mvc.perform(get("/overview/sign-in.css")).andExpect(status().isOk());
        mvc.perform(get("/overview/dashboard-preview.jpg")).andExpect(status().isOk());
        mvc.perform(get("/dashboard.js")).andExpect(status().isFound());
    }

    @Test
    void anonymousApiRequestsReturnAnErrorWithoutALoginRedirect() throws Exception {
        mvc.perform(get("/api/v1/probe").accept(MediaType.TEXT_HTML))
                .andExpect(status().isUnauthorized());
        mvc.perform(post("/api/v1/documents"))
                .andExpect(status().isForbidden());
    }

    @RestController
    static class ProbeController {
        @GetMapping("/api/v1/probe")
        String probe() {
            return "ok";
        }
    }
}
