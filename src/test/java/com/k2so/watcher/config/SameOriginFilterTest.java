package com.k2so.watcher.config;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

class SameOriginFilterTest {

    private final SameOriginFilter filter = new SameOriginFilter();

    private MockHttpServletRequest request(String method) {
        MockHttpServletRequest request = new MockHttpServletRequest(method, "/admin/backup/restore");
        request.addHeader("Host", "192.168.1.10:8080");
        return request;
    }

    private MockFilterChain run(MockHttpServletRequest request, MockHttpServletResponse response) throws Exception {
        MockFilterChain chain = new MockFilterChain();
        filter.doFilter(request, response, chain);
        return chain;
    }

    @Test
    void allowsGetFromAnyOrigin() throws Exception {
        MockHttpServletRequest request = request("GET");
        request.addHeader("Origin", "http://evil.example");
        MockHttpServletResponse response = new MockHttpServletResponse();

        assertNotNull(run(request, response).getRequest());
        assertEquals(200, response.getStatus());
    }

    @Test
    void allowsPostWithSameOrigin() throws Exception {
        MockHttpServletRequest request = request("POST");
        request.addHeader("Origin", "http://192.168.1.10:8080");
        MockHttpServletResponse response = new MockHttpServletResponse();

        assertNotNull(run(request, response).getRequest());
    }

    @Test
    void blocksPostWithForeignOrigin() throws Exception {
        MockHttpServletRequest request = request("POST");
        request.addHeader("Origin", "http://evil.example");
        MockHttpServletResponse response = new MockHttpServletResponse();

        assertNull(run(request, response).getRequest());
        assertEquals(403, response.getStatus());
    }

    @Test
    void blocksPostWithSameHostDifferentPort() throws Exception {
        MockHttpServletRequest request = request("POST");
        request.addHeader("Origin", "http://192.168.1.10:9999");
        MockHttpServletResponse response = new MockHttpServletResponse();

        assertNull(run(request, response).getRequest());
        assertEquals(403, response.getStatus());
    }

    @Test
    void blocksPostWithNullOrigin() throws Exception {
        MockHttpServletRequest request = request("POST");
        request.addHeader("Origin", "null");
        MockHttpServletResponse response = new MockHttpServletResponse();

        assertNull(run(request, response).getRequest());
        assertEquals(403, response.getStatus());
    }

    @Test
    void fallsBackToRefererWhenNoOrigin() throws Exception {
        MockHttpServletRequest ok = request("POST");
        ok.addHeader("Referer", "http://192.168.1.10:8080/admin/settings");
        assertNotNull(run(ok, new MockHttpServletResponse()).getRequest());

        MockHttpServletRequest bad = request("POST");
        bad.addHeader("Referer", "http://evil.example/page");
        MockHttpServletResponse response = new MockHttpServletResponse();
        assertNull(run(bad, response).getRequest());
        assertEquals(403, response.getStatus());
    }

    @Test
    void allowsNonBrowserClientWithoutOriginOrReferer() throws Exception {
        MockHttpServletRequest request = request("POST");
        MockHttpServletResponse response = new MockHttpServletResponse();

        assertNotNull(run(request, response).getRequest());
    }

    @Test
    void blocksDeleteWithForeignOrigin() throws Exception {
        MockHttpServletRequest request = request("DELETE");
        request.addHeader("Origin", "https://evil.example");
        MockHttpServletResponse response = new MockHttpServletResponse();

        assertNull(run(request, response).getRequest());
        assertEquals(403, response.getStatus());
    }
}
