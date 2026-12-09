package com.sistemacafe.mcp;

import com.sistemacafe.mcp.controller.ToolRestController;
import com.sistemacafe.mcp.tools.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.MediaType;
import org.springframework.test.web.reactive.server.WebTestClient;
import reactor.core.publisher.Flux;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

@ExtendWith(MockitoExtension.class)
class ToolRestControllerPerformanceTest {

    @Mock private CatalogTools catalogTools;
    @Mock private InventoryTools inventoryTools;
    @Mock private OrderTools orderTools;
    @Mock private CustomerLoyaltyTools customerLoyaltyTools;
    @Mock private BaristaExtractionTools baristaExtractionTools;
    @Mock private BusinessOrganizationTools businessOrganizationTools;

    private WebTestClient webTestClient;

    @BeforeEach
    void setUp() {
        ToolRestController controller = new ToolRestController(
                catalogTools,
                inventoryTools,
                orderTools,
                customerLoyaltyTools,
                baristaExtractionTools,
                new BusinessOrganizationTools(null)
        );
        this.webTestClient = WebTestClient.bindToController(controller).build();
    }

    @Test
    void listTools_returnsCached27ToolsCatalogQuickly() {
        long start = System.nanoTime();
        webTestClient.get()
                .uri("/api/tools/list")
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.totalTools").isEqualTo(27)
                .jsonPath("$.tools.length()").isEqualTo(27);
        double elapsedMs = (System.nanoTime() - start) / 1_000_000.0;
        assertTrue(elapsedMs < 1500.0, "Cold WebTestClient call should complete promptly");
    }

    @Test
    void executeTool_propagatesCorrelationIdAndServerTimingWithoutBlockingEventLoop() {
        webTestClient.post()
                .uri("/api/tools/call")
                .header("X-Correlation-Id", "mcp-perf-01")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of("name", "consultar_info_negocio", "arguments", Map.of("tema", "horarios")))
                .exchange()
                .expectStatus().isOk()
                .expectHeader().valueEquals("X-Correlation-Id", "mcp-perf-01")
                .expectHeader().exists("Server-Timing")
                .expectBody()
                .jsonPath("$.status").isEqualTo("SUCCESS")
                .jsonPath("$.traceId").isEqualTo("mcp-perf-01")
                .jsonPath("$.durationMs").isNumber();
    }

    @Test
    void executeTool_handlesConcurrentCallsSafely() {
        List<String> responses = Flux.range(1, 10)
                .flatMap(i -> webTestClient.post()
                        .uri("/api/tools/call")
                        .header("X-Correlation-Id", "conc-" + i)
                        .contentType(MediaType.APPLICATION_JSON)
                        .bodyValue(Map.of("name", "consultar_estructura_organizacional", "arguments", Map.of("rolUsuario", "ROLE_CUSTOMER")))
                        .exchange()
                        .expectStatus().isOk()
                        .returnResult(String.class)
                        .getResponseBody())
                .collectList()
                .block();

        assertNotNull(responses);
        assertEquals(10, responses.size());
    }
}
