package com.thinklab.domain.exception;

import com.thinklab.kit.web.GlobalExceptionHandler;
import io.micronaut.http.HttpHeaders;
import io.micronaut.http.HttpRequest;
import io.micronaut.http.HttpResponse;
import io.micronaut.http.HttpStatus;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ErrorContractTest {

    private GlobalExceptionHandler exceptionHandler;
    private HttpRequest<?> request;
    private HttpHeaders headers;

    @BeforeEach
    void setUp() {
        exceptionHandler = new GlobalExceptionHandler(List.of());
        request = Mockito.mock(HttpRequest.class);
        headers = Mockito.mock(HttpHeaders.class);
        Mockito.when(request.getPath()).thenReturn("/compliance-audit-ledger/v1/test");
        Mockito.when(request.getAttribute(Mockito.eq("traceId"), Mockito.eq(String.class))).thenReturn(Optional.empty());
        Mockito.when(request.getHeaders()).thenReturn(headers);
        Mockito.when(headers.get("X-Trace-Id")).thenReturn(null);
    }

    private Map<String, Object> assertProblem(HttpResponse<Map<String, Object>> response, HttpStatus status, String code) {
        assertNotNull(response);
        assertEquals(status, response.getStatus());
        Map<String, Object> body = response.body();
        assertNotNull(body);
        assertEquals(status.getCode(), body.get("status"));
        assertEquals(code, body.get("error_code"));
        assertEquals("/compliance-audit-ledger/v1/test", body.get("instance"));
        assertNotNull(body.get("timestamp"));
        assertNotNull(body.get("title"));
        assertNotNull(body.get("type"));
        return body;
    }

    @Test
    @DisplayName("LedgerEntryNotFoundException maps to 404 with ERR-LED-00404")
    void notFound() {
        UUID id = UUID.randomUUID();

        Map<String, Object> body = assertProblem(exceptionHandler.handle(request, new LedgerEntryNotFoundException(id)),
                HttpStatus.NOT_FOUND, "ERR-LED-00404");

        assertTrue(body.get("detail").toString().contains(id.toString()));
        assertEquals("https://api.thinklab.com/errors/err-led-00404", body.get("type"));
    }

    @Test
    @DisplayName("AnchoringNotConfiguredException maps to 503 with ERR-LED-00503")
    void anchoringNotConfigured() {
        assertProblem(exceptionHandler.handle(request, new com.thinklab.domain.exception.AnchoringNotConfiguredException()), HttpStatus.SERVICE_UNAVAILABLE, "ERR-LED-00503");
    }

    @Test
    @DisplayName("ChainConflictException maps to 409 Conflict with ERR-LED-00409")
    void chainConflictIs409() {
        Map<String, Object> body = assertProblem(exceptionHandler.handle(request, new ChainConflictException("position taken")),
                HttpStatus.CONFLICT, "ERR-LED-00409");

        assertEquals("position taken", body.get("detail"));
    }

    @Test
    @DisplayName("LedgerEntryNotFoundException also accepts a message of its own")
    void withItsOwnMessage() {
        assertProblem(exceptionHandler.handle(request, new LedgerEntryNotFoundException("x")), HttpStatus.NOT_FOUND, "ERR-LED-00404");
    }
}
