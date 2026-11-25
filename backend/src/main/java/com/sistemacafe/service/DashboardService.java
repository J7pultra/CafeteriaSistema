package com.sistemacafe.service;

import com.sistemacafe.dto.DashboardMetricDto;

/**
 * Contrato de servicios para agregación de métricas operativas y analíticas del negocio.
 */
public interface DashboardService {

    /**
     * Consolida ingresos, órdenes por estado, distribución de clientes, alertas de stock y productos líderes.
     *
     * @return objeto agregado con las métricas ejecutivas de la cafetería
     */
    DashboardMetricDto getDashboardMetrics();
}
