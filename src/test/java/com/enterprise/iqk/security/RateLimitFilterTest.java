package com.enterprise.iqk.security;

import com.enterprise.iqk.config.properties.RateLimitProperties;
import jakarta.servlet.ServletException;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.io.IOException;

import static org.junit.jupiter.api.Assertions.assertEquals;

class RateLimitFilterTest {

    @Test
    void shouldBlockWhenTooManyRequests() throws ServletException, IOException {
        RateLimitProperties props = new RateLimitProperties();
        props.setEnabled(true);
        props.setCapacity(1);
        props.setRefillTokens(1);
        props.setRefillSeconds(60);
        props.setUserLimitEnabled(false);

        RateLimitFilter filter = new RateLimitFilter(props, new UserRateLimitService(props));

        MockHttpServletRequest req1 = new MockHttpServletRequest("GET", "/ai/chat");
        MockHttpServletResponse resp1 = new MockHttpServletResponse();
        filter.doFilter(req1, resp1, new MockFilterChain());
        assertEquals(200, resp1.getStatus());

        MockHttpServletRequest req2 = new MockHttpServletRequest("GET", "/ai/chat");
        MockHttpServletResponse resp2 = new MockHttpServletResponse();
        filter.doFilter(req2, resp2, new MockFilterChain());
        assertEquals(429, resp2.getStatus());
    }

    @Test
    void shouldBlockUserSlidingWindowByPlan() throws ServletException, IOException {
        RateLimitProperties props = new RateLimitProperties();
        props.setEnabled(true);
        props.setCapacity(100);
        props.setRefillTokens(100);
        props.setUserRequestsPerMinute(1);
        props.getPlans().put("free", new RateLimitProperties.PlanQuota(10, 100));
        RateLimitFilter filter = new RateLimitFilter(props, new UserRateLimitService(props));

        org.springframework.security.core.context.SecurityContextHolder.getContext().setAuthentication(
                new org.springframework.security.authentication.UsernamePasswordAuthenticationToken("alice", "jwt"));
        try {
            MockHttpServletRequest req1 = new MockHttpServletRequest("GET", "/ai/chat");
            MockHttpServletResponse resp1 = new MockHttpServletResponse();
            filter.doFilter(req1, resp1, new MockFilterChain());
            assertEquals(200, resp1.getStatus());

            MockHttpServletRequest req2 = new MockHttpServletRequest("GET", "/ai/chat");
            MockHttpServletResponse resp2 = new MockHttpServletResponse();
            filter.doFilter(req2, resp2, new MockFilterChain());
            assertEquals(429, resp2.getStatus());
        } finally {
            org.springframework.security.core.context.SecurityContextHolder.clearContext();
        }
    }
}
