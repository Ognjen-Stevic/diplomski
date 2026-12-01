package com.ognjen.diplomski.auth;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import org.junit.jupiter.api.Test;

class ApiExceptionHandlerTests {
    private final ApiExceptionHandler handler = new ApiExceptionHandler();
    private final HttpServletRequest request = request();

    @Test
    void expectedClientDisconnectDoesNotCreateAnotherResponse() {
        var disconnected = new RuntimeException("JSON serialization failed",
                new IOException("Broken pipe"));

        assertNull(handler.unexpected(disconnected, request));
    }

    @Test
    void genuineUnexpectedFailureStillReturnsInternalServerError() {
        var response = handler.unexpected(new IllegalStateException("actual failure"), request);

        assertNotNull(response);
        assertEquals(500, response.getStatusCode().value());
        assertEquals("INTERNAL_ERROR", response.getBody().code());
    }

    private static HttpServletRequest request() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getMethod()).thenReturn("GET");
        when(request.getRequestURI()).thenReturn("/api/ai/admin/report");
        return request;
    }
}
