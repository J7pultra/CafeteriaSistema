package com.sistemacafe;

import com.sistemacafe.exception.DuplicateResourceException;
import com.sistemacafe.exception.ExternalServiceException;
import com.sistemacafe.exception.GlobalExceptionHandler;
import com.sistemacafe.exception.InsufficientStockException;
import com.sistemacafe.exception.InvalidOrderTransitionException;
import com.sistemacafe.exception.InvalidTokenException;
import com.sistemacafe.exception.UnauthorizedOperationException;
import io.jsonwebtoken.ExpiredJwtException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class GlobalExceptionHandlerTest {

    private MockMvc mockMvc;

    @RestController
    static class TestProbeController {
        @GetMapping("/probe/stock")
        public void stock() {
            throw new InsufficientStockException("Cappuccino", 2, 5);
        }

        @GetMapping("/probe/transition")
        public void transition() {
            throw new InvalidOrderTransitionException("Transición inválida");
        }

        @GetMapping("/probe/duplicate")
        public void duplicate() {
            throw new DuplicateResourceException("SKU duplicado");
        }

        @GetMapping("/probe/unauthorized")
        public void unauthorized() {
            throw new UnauthorizedOperationException("Operación no autorizada");
        }

        @GetMapping("/probe/token")
        public void token() {
            throw new InvalidTokenException("Refresh token corrupto");
        }

        @GetMapping("/probe/expired-jwt")
        public void expiredJwt() {
            throw new ExpiredJwtException(null, null, "expired");
        }

        @GetMapping("/probe/external")
        public void external() {
            throw new ExternalServiceException("Redis temporalmente no disponible");
        }

        @GetMapping("/probe/db-integrity")
        public void dbIntegrity() {
            throw new DataIntegrityViolationException("ERROR: duplicate key value violates unique constraint uk_users_email");
        }

        @GetMapping("/probe/optimistic")
        public void optimistic() {
            throw new OptimisticLockingFailureException("version mismatch");
        }

        @GetMapping("/probe/param")
        public String param(@RequestParam Integer id) {
            return "ok:" + id;
        }

        @GetMapping("/probe/unhandled")
        public void unhandled() {
            throw new RuntimeException("jdbc:postgresql://secret-internal-host:5432/db");
        }
    }

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.standaloneSetup(new TestProbeController())
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @Test
    @DisplayName("Debe responder 422 con errorCode INSUFFICIENT_STOCK")
    void shouldHandleInsufficientStock() throws Exception {
        mockMvc.perform(get("/probe/stock"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.errorCode").value("INSUFFICIENT_STOCK"))
                .andExpect(jsonPath("$.traceId").isNotEmpty());
    }

    @Test
    @DisplayName("Debe responder 422 con errorCode INVALID_ORDER_STATE_TRANSITION")
    void shouldHandleInvalidTransition() throws Exception {
        mockMvc.perform(get("/probe/transition"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.errorCode").value("INVALID_ORDER_STATE_TRANSITION"));
    }

    @Test
    @DisplayName("Debe responder 409 con errorCode DUPLICATE_RESOURCE")
    void shouldHandleDuplicateResource() throws Exception {
        mockMvc.perform(get("/probe/duplicate"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("DUPLICATE_RESOURCE"));
    }

    @Test
    @DisplayName("Debe responder 401 para token inválido, JWT expirado y operación no autorizada")
    void shouldHandleAuthExceptions() throws Exception {
        mockMvc.perform(get("/probe/unauthorized"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.errorCode").value("UNAUTHORIZED_OPERATION"));

        mockMvc.perform(get("/probe/token"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.errorCode").value("INVALID_TOKEN"));

        mockMvc.perform(get("/probe/expired-jwt"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.errorCode").value("TOKEN_EXPIRED"));
    }

    @Test
    @DisplayName("Debe responder 503 para fallos de servicio externo")
    void shouldHandleExternalServiceException() throws Exception {
        mockMvc.perform(get("/probe/external"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.errorCode").value("EXTERNAL_SERVICE_UNAVAILABLE"));
    }

    @Test
    @DisplayName("Debe responder 409 sin filtrar SQL en DataIntegrityViolationException ni OptimisticLockingFailureException")
    void shouldHandleDataConflictWithoutLeakingSql() throws Exception {
        mockMvc.perform(get("/probe/db-integrity"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("DATA_INTEGRITY_VIOLATION"))
                .andExpect(jsonPath("$.message").value(not(containsString("uk_users_email"))));

        mockMvc.perform(get("/probe/optimistic"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("OPTIMISTIC_LOCK_CONFLICT"));
    }

    @Test
    @DisplayName("Debe responder 405 y 400 para método no soportado y parámetros inválidos")
    void shouldHandleMethodAndParameterErrors() throws Exception {
        mockMvc.perform(post("/probe/stock"))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(jsonPath("$.errorCode").value("METHOD_NOT_ALLOWED"));

        mockMvc.perform(get("/probe/param"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("MISSING_PARAMETER"))
                .andExpect(jsonPath("$.details.id").exists());

        mockMvc.perform(get("/probe/param").param("id", "abc"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("INVALID_PARAMETER_TYPE"))
                .andExpect(jsonPath("$.details.id").exists());
    }

    @Test
    @DisplayName("Debe responder 500 enmascarando el mensaje interno con traceId")
    void shouldMaskInternalErrorOn500() throws Exception {
        mockMvc.perform(get("/probe/unhandled"))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.errorCode").value("INTERNAL_SERVER_ERROR"))
                .andExpect(jsonPath("$.traceId").isNotEmpty())
                .andExpect(jsonPath("$.message").value(not(containsString("secret-internal-host"))));
    }
}
