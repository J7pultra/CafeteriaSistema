package com.sistemacafe.controller;

import com.sistemacafe.dto.DashboardMetricDto;
import com.sistemacafe.dto.common.ApiResponse;
import com.sistemacafe.service.DashboardService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Controlador REST dedicado a la consulta de indicadores ejecutivos de negocio y alertas
 * operativas consolidadas en tiempo real (ingresos, órdenes, clientes activos, inventario crítico
 * y productos más vendidos).
 */
@RestController
@RequestMapping("/api/v1/dashboard")
@RequiredArgsConstructor
@Tag(name = "Dashboard", description = "Endpoints de analítica y métricas de negocio en tiempo real")
public class DashboardController {

    private final DashboardService dashboardService;

    /**
     * Retorna el tablero consolidado de métricas ejecutivas respaldado por caché Redis
     * ({@code dashboard_metrics} con TTL de 5 minutos) para reducir carga analítica sobre PostgreSQL.
     *
     * <p>Seguridad {@code @PreAuthorize("hasAuthority('DASHBOARD_VIEW')")}: restringido únicamente
     * a perfiles administrativos autorizados para visualizar KPIs financieros.
     *
     * @return respuesta {@link ApiResponse} con {@link DashboardMetricDto}
     */
    @GetMapping("/metrics")
    @PreAuthorize("hasAuthority('DASHBOARD_VIEW')")
    @Operation(summary = "Obtener métricas ejecutivas de negocio", description = "Retorna ingresos semanales, número de órdenes, nuevos clientes y alertas de inventario")
    public ResponseEntity<ApiResponse<DashboardMetricDto>> getDashboardMetrics() {
        // Consultar métricas cacheadas en Redis o agregadas transaccionalmente desde los repositorios.
        return ResponseEntity.ok(ApiResponse.ok(
                "Métricas ejecutivas consultadas exitosamente",
                dashboardService.getDashboardMetrics()
        ));
    }
}
