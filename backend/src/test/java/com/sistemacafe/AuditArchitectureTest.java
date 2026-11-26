package com.sistemacafe;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sistemacafe.audit.AuditSanitizer;
import com.sistemacafe.domain.enums.AuditActionType;
import com.sistemacafe.domain.enums.ProductCategory;
import com.sistemacafe.domain.model.AuditLog;
import com.sistemacafe.domain.repository.AuditLogRepository;
import com.sistemacafe.dto.AiAuditLogRequestDto;
import com.sistemacafe.dto.LoginRequestDto;
import com.sistemacafe.dto.ProductRequestDto;
import com.sistemacafe.dto.ProductResponseDto;
import com.sistemacafe.dto.ProductStockUpdateDto;
import com.sistemacafe.service.ProductService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class AuditArchitectureTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private AuditSanitizer auditSanitizer;

    @Autowired
    private AuditLogRepository auditLogRepository;

    @Autowired
    private ProductService productService;

    @Test
    @DisplayName("AuditSanitizer debe redactar contraseñas, tokens JWT y encabezados Bearer")
    void shouldRedactSecretsFromAuditPayloads() {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("username", "admin");
        payload.put("password", "SuperSecret123!");
        payload.put("accessToken", "eyJhbGciOiJIUzI1NiJ9.abc.def");
        payload.put("note", "Bearer eyJhbGciOiJIUzI1NiJ9.payload.sig");

        String json = auditSanitizer.toSanitizedJson(payload);

        assertThat(json).contains("\"username\":\"admin\"");
        assertThat(json).contains("\"[REDACTED]\"");
        assertThat(json).doesNotContain("SuperSecret123!");
        assertThat(json).doesNotContain("eyJhbGciOiJIUzI1NiJ9");
    }

    @Test
    @DisplayName("CorrelationIdFilter debe propagar X-Correlation-Id en respuesta HTTP y traceId")
    void shouldPropagateCorrelationIdHeaderAndTraceId() throws Exception {
        mockMvc.perform(get("/api/v1/products")
                        .header("X-Correlation-Id", "trace-audit-2026"))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Correlation-Id", "trace-audit-2026"))
                .andExpect(jsonPath("$.traceId").value("trace-audit-2026"));
    }

    @Test
    @WithMockUser(username = "admin_audit", authorities = {"ROLE_ADMIN", "PRODUCT_CREATE", "PRODUCT_UPDATE", "STOCK_ADJUST"})
    @DisplayName("Aspecto @Audited debe registrar CREATE, UPDATE (con estado previo/nuevo) y STOCK_ADJUST sin permitir borrado")
    void shouldAuditProductLifecycleViaAopAndEnforceImmutability() {
        MDC.put("traceId", "aop-lifecycle-01");
        try {
            ProductResponseDto created = productService.createProduct(ProductRequestDto.builder()
                    .sku("AUD-ESP-01")
                    .name("Espresso Auditoría")
                    .unitPrice(new BigDecimal("2.80"))
                    .stockQuantity(20)
                    .category(ProductCategory.BEBIDAS_CALIENTES)
                    .active(true)
                    .build());

            productService.updateProduct(created.getId(), ProductRequestDto.builder()
                    .sku("AUD-ESP-01")
                    .name("Espresso Auditoría Premium")
                    .unitPrice(new BigDecimal("3.20"))
                    .stockQuantity(20)
                    .category(ProductCategory.BEBIDAS_CALIENTES)
                    .active(true)
                    .build());

            productService.updateStock(created.getId(), ProductStockUpdateDto.builder()
                    .quantity(5)
                    .operation(ProductStockUpdateDto.StockOperation.ADD)
                    .build());
        } finally {
            MDC.remove("traceId");
        }

        List<AuditLog> logs = auditLogRepository.findAll().stream()
                .filter(l -> "aop-lifecycle-01".equals(l.getTraceId()))
                .toList();
        assertThat(logs).hasSize(3);

        AuditLog updateLog = logs.stream()
                .filter(l -> l.getActionType() == AuditActionType.UPDATE)
                .findFirst()
                .orElseThrow();
        assertThat(updateLog.getActorUsername()).isEqualTo("admin_audit");
        assertThat(updateLog.getEntityName()).isEqualTo("Product");
        assertThat(updateLog.getPreviousStateJson()).contains("Espresso Auditoría");
        assertThat(updateLog.getNewStateJson()).contains("Espresso Auditoría Premium");

        AuditLog stockLog = logs.stream()
                .filter(l -> l.getActionType() == AuditActionType.STOCK_ADJUST)
                .findFirst()
                .orElseThrow();
        assertThat(stockLog.getNewStateJson()).contains("\"stockQuantity\":25");

        assertThatThrownBy(() -> auditLogRepository.delete(updateLog))
                .isInstanceOf(Exception.class)
                .hasMessageContaining("inmutable");
    }

    @Test
    @DisplayName("SecurityAuditListener debe registrar LOGIN_SUCCESS y LOGIN_FAILURE sin exponer contraseñas")
    void shouldAuditLoginSuccessAndFailure() throws Exception {
        LoginRequestDto validLogin = LoginRequestDto.builder()
                .usernameOrEmail("admin")
                .password("admin123")
                .build();

        mockMvc.perform(post("/api/v1/auth/login")
                        .header("X-Correlation-Id", "login-ok-01")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(validLogin)))
                .andExpect(status().isOk());

        LoginRequestDto badLogin = LoginRequestDto.builder()
                .usernameOrEmail("admin")
                .password("ClaveIncorrecta999!")
                .build();

        mockMvc.perform(post("/api/v1/auth/login")
                        .header("X-Correlation-Id", "login-fail-02")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(badLogin)))
                .andExpect(status().isUnauthorized());

        List<AuditLog> logs = auditLogRepository.findAll();
        assertThat(logs).anyMatch(l -> l.getActionType() == AuditActionType.LOGIN_SUCCESS
                && "login-ok-01".equals(l.getTraceId()));
        assertThat(logs).anyMatch(l -> l.getActionType() == AuditActionType.LOGIN_FAILURE
                && "login-fail-02".equals(l.getTraceId())
                && !l.getNewStateJson().contains("ClaveIncorrecta999!"));
    }

    @Test
    @WithMockUser(username = "barista_auditor", authorities = {"ROLE_BARISTA", "AUDIT_WRITE"})
    @DisplayName("GET /api/v1/audit-logs sin AUDIT_READ debe retornar 403 y registrarse como ACCESS_DENIED")
    void shouldDenyAndAuditUnauthorizedAuditRead() throws Exception {
        mockMvc.perform(get("/api/v1/audit-logs")
                        .header("X-Correlation-Id", "deny-audit-01"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("ACCESS_DENIED"));

        List<AuditLog> logs = auditLogRepository.findAll();
        assertThat(logs).anyMatch(l -> l.getActionType() == AuditActionType.ACCESS_DENIED
                && "deny-audit-01".equals(l.getTraceId())
                && "barista_auditor".equals(l.getActorUsername()));
    }

    @Test
    @WithMockUser(username = "admin_auditor", authorities = {"ROLE_ADMIN", "AUDIT_READ", "AUDIT_WRITE"})
    @DisplayName("POST /api/v1/audit-logs/ai-tool y GET /api/v1/audit-logs deben registrar y filtrar eventos IA")
    void shouldRecordAndSearchAiToolExecutionAudit() throws Exception {
        AiAuditLogRequestDto aiRequest = AiAuditLogRequestDto.builder()
                .toolName("ajustar_inventario_producto")
                .actorUsername("barista_ia")
                .actorRole("ROLE_BARISTA")
                .entityName("Product")
                .entityId("10")
                .argumentsSummary("{\"sku\":\"CAF-01\",\"password\":\"mustRedact\"}")
                .resultSummary("Stock actualizado")
                .riskScore(65)
                .traceId("ai-trace-777")
                .blocked(false)
                .build();

        mockMvc.perform(post("/api/v1/audit-logs/ai-tool")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(aiRequest)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.actionType").value("AI_TOOL_EXECUTION"))
                .andExpect(jsonPath("$.data.riskScore").value(65));

        mockMvc.perform(get("/api/v1/audit-logs")
                        .param("actionType", "AI_TOOL_EXECUTION")
                        .param("traceId", "ai-trace-777"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.content[0].actorUsername").value("barista_ia"))
                .andExpect(jsonPath("$.data.content[0].riskScore").value(65));
    }
}
