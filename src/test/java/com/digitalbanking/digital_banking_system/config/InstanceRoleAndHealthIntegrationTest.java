package com.digitalbanking.digital_banking_system.config;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
class InstanceRoleAndHealthIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Test
    @DisplayName("Should expose /healthz with instance metadata and diagnostic headers")
    void healthz_ReturnsUpAndHeaders() throws Exception {
        mockMvc.perform(get("/healthz"))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Instance-Name", "test-node"))
                .andExpect(header().string("X-Instance-Role", "all"))
                .andExpect(jsonPath("$.status").value("UP"))
                .andExpect(jsonPath("$.shardCount").value(5));
    }

    @Test
    @DisplayName("Auth role node should allow auth endpoints and block banking transaction endpoints")
    void authRoleFilter_BlocksBankingEndpoints() throws Exception {
        InstanceRoleAndShardFilter authFilter = new InstanceRoleAndShardFilter("pc1-auth1", "auth", 5);

        MockHttpServletRequest allowedReq = new MockHttpServletRequest("POST", "/api/v1/auth/login");
        MockHttpServletResponse allowedRes = new MockHttpServletResponse();
        authFilter.doFilter(allowedReq, allowedRes, new MockFilterChain());
        assertThat(allowedRes.getStatus()).isEqualTo(200);
        assertThat(allowedRes.getHeader("X-Instance-Name")).isEqualTo("pc1-auth1");

        MockHttpServletRequest blockedReq = new MockHttpServletRequest("POST", "/api/v1/transactions/deposit");
        MockHttpServletResponse blockedRes = new MockHttpServletResponse();
        authFilter.doFilter(blockedReq, blockedRes, new MockFilterChain());
        assertThat(blockedRes.getStatus()).isEqualTo(403);
    }

    @Test
    @DisplayName("App role node should block direct login/auth requests and allow banking endpoints")
    void appRoleFilter_BlocksAuthEndpoints() throws Exception {
        InstanceRoleAndShardFilter appFilter = new InstanceRoleAndShardFilter("pc1-app1", "app", 5);

        MockHttpServletRequest blockedLogin = new MockHttpServletRequest("POST", "/login");
        MockHttpServletResponse blockedLoginRes = new MockHttpServletResponse();
        appFilter.doFilter(blockedLogin, blockedLoginRes, new MockFilterChain());
        assertThat(blockedLoginRes.getStatus()).isEqualTo(403);

        MockHttpServletRequest allowedHealth = new MockHttpServletRequest("GET", "/healthz");
        MockHttpServletResponse allowedHealthRes = new MockHttpServletResponse();
        appFilter.doFilter(allowedHealth, allowedHealthRes, new MockFilterChain());
        assertThat(allowedHealthRes.getStatus()).isEqualTo(200);
        assertThat(allowedHealthRes.getHeader("X-Instance-Name")).isEqualTo("pc1-app1");
    }
}
