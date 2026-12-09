package com.sistemacafe.service.impl;

import com.sistemacafe.domain.enums.OrderStatus;
import com.sistemacafe.domain.enums.ProductCategory;
import com.sistemacafe.domain.model.Customer;
import com.sistemacafe.domain.repository.CustomerRepository;
import com.sistemacafe.domain.repository.OrderItemRepository;
import com.sistemacafe.domain.repository.OrderRepository;
import com.sistemacafe.domain.repository.ProductRepository;
import com.sistemacafe.dto.DashboardMetricDto;
import com.sistemacafe.dto.TopProductDto;
import com.sistemacafe.service.DashboardService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Implementación de {@link DashboardService} para consolidar métricas operativas con caché.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class DashboardServiceImpl implements DashboardService {

    private static final int LOW_STOCK_THRESHOLD = 10;
    private static final int TOP_PRODUCTS_LIMIT = 5;
    private static final List<OrderStatus> TRACKED_STATUSES = List.of(
            OrderStatus.PENDIENTE,
            OrderStatus.CONFIRMADO,
            OrderStatus.EN_PREPARACION,
            OrderStatus.LISTO,
            OrderStatus.ENTREGADO,
            OrderStatus.CANCELADO);
    private static final List<OrderStatus> ACTIVE_STATUSES = List.of(
            OrderStatus.PENDIENTE,
            OrderStatus.CONFIRMADO,
            OrderStatus.EN_PREPARACION,
            OrderStatus.LISTO);
    private static final List<String> CUSTOMER_TIERS = List.of("BRONZE", "SILVER", "GOLD", "PLATINUM");
    private static final List<ProductCategory> TRACKED_CATEGORIES = List.of(
            ProductCategory.BEBIDAS_CALIENTES,
            ProductCategory.BEBIDAS_FRIAS,
            ProductCategory.REPOSTERIA,
            ProductCategory.DESAYUNOS,
            ProductCategory.SNACKS,
            ProductCategory.OTROS);

    private final OrderRepository orderRepository;
    private final OrderItemRepository orderItemRepository;
    private final CustomerRepository customerRepository;
    private final ProductRepository productRepository;

    /**
     * Calcula y consolida todas las métricas operativas y financieras de la cafetería,
     * cacheando el resultado en Redis bajo {@code dashboard_metrics::summary}.
     *
     * @return resumen con ingresos totales/semanales, pedidos por estado, clientes por tier y top productos.
     */
    @Override
    @Transactional(readOnly = true)
    @Cacheable(value = "dashboard_metrics", key = "'summary'")
    public DashboardMetricDto getDashboardMetrics() {
        // Paso 1: Definir ventana móvil de 7 días para métricas semanales
        LocalDateTime now = LocalDateTime.now();
        LocalDateTime oneWeekAgo = now.minusDays(7);

        // Paso 2: Agregar ingresos excluyendo pedidos CANCELADO
        BigDecimal totalRevenue = defaultZero(orderRepository.calculateTotalRevenue(OrderStatus.CANCELADO));
        BigDecimal weeklyRevenue = defaultZero(
                orderRepository.calculateTotalRevenueBetween(OrderStatus.CANCELADO, oneWeekAgo, now));

        // Paso 3: Consultar conteos globales, semanales y productos en alerta de stock bajo
        long totalOrders = orderRepository.count();
        long weeklyOrders = orderRepository.countOrdersCreatedBetween(oneWeekAgo, now);
        long totalCustomers = customerRepository.count();
        long weeklyNewCustomers = customerRepository.countCustomersCreatedBetween(oneWeekAgo, now);
        long lowStockCount = productRepository
                .findByStockQuantityLessThanEqualAndActiveTrue(LOW_STOCK_THRESHOLD)
                .size();

        return DashboardMetricDto.builder()
                .totalRevenue(totalRevenue)
                .totalRevenueWeek(weeklyRevenue)
                .totalOrders(totalOrders)
                .totalOrdersWeek(weeklyOrders)
                .newCustomersWeek(weeklyNewCustomers)
                .totalCustomers(totalCustomers)
                .lowStockProductsCount(lowStockCount)
                .activeOrders(countActiveOrders())
                .ordersByStatus(buildOrderStatusBreakdown())
                .customersByTier(buildCustomerTierDistribution())
                .salesByCategory(buildSalesByCategory())
                .topSellingProducts(findTopSellingProducts())
                .salesByRoastLevel(Collections.emptyMap())
                .build();
    }

    /** Devuelve {@link BigDecimal#ZERO} cuando una agregación SQL retorna {@code null}. */
    private BigDecimal defaultZero(BigDecimal amount) {
        return amount != null ? amount : BigDecimal.ZERO;
    }

    /** Construye el desglose de cantidad de pedidos para cada estado del flujo operativo. */
    private Map<String, Long> buildOrderStatusBreakdown() {
        Map<String, Long> breakdown = new LinkedHashMap<>();
        for (OrderStatus status : TRACKED_STATUSES) {
            breakdown.put(status.name(), orderRepository.countByStatus(status));
        }
        return breakdown;
    }

    /** Suma los pedidos actualmente en curso (de PENDIENTE a LISTO). */
    private long countActiveOrders() {
        long active = 0L;
        for (OrderStatus status : ACTIVE_STATUSES) {
            active += orderRepository.countByStatus(status);
        }
        return active;
    }

    /** Agrupa clientes activos según su nivel de fidelidad (BRONZE, SILVER, GOLD, PLATINUM). */
    private Map<String, Long> buildCustomerTierDistribution() {
        Map<String, Long> distribution = new LinkedHashMap<>();
        for (String tier : CUSTOMER_TIERS) {
            distribution.put(tier, 0L);
        }
        for (Customer customer : customerRepository.findAll()) {
            if (!customer.isActive()) {
                continue;
            }
            String tier = customer.getTier() != null ? customer.getTier().name() : "BRONZE";
            distribution.put(tier, distribution.getOrDefault(tier, 0L) + 1);
        }
        return distribution;
    }

    /** Suma montos vendidos por categoría de producto excluyendo pedidos cancelados. */
    private Map<String, BigDecimal> buildSalesByCategory() {
        Map<String, BigDecimal> salesByCategory = new LinkedHashMap<>();
        for (ProductCategory category : TRACKED_CATEGORIES) {
            salesByCategory.put(category.name(), BigDecimal.ZERO);
        }

        try {
            List<Object[]> categorySales = orderItemRepository.sumSalesByCategory(OrderStatus.CANCELADO);
            for (Object[] row : categorySales) {
                if (row != null && row.length >= 2 && row[0] != null && row[1] != null) {
                    ProductCategory category = (ProductCategory) row[0];
                    salesByCategory.put(category.name(), toBigDecimal(row[1]));
                }
            }
        } catch (Exception ex) {
            log.warn("Error al agregar ventas por categoría: {}", ex.getMessage());
        }
        return salesByCategory;
    }

    /** Obtiene el ranking de los {@code TOP_PRODUCTS_LIMIT} productos más vendidos. */
    private List<TopProductDto> findTopSellingProducts() {
        List<TopProductDto> topSelling = new ArrayList<>();
        try {
            List<Object[]> rows = orderItemRepository.findTopSellingProducts(
                    OrderStatus.CANCELADO, PageRequest.of(0, TOP_PRODUCTS_LIMIT));
            for (Object[] row : rows) {
                if (row != null && row.length >= 4) {
                    topSelling.add(mapTopProductRow(row));
                }
            }
        } catch (Exception ex) {
            log.warn("Error al calcular productos más vendidos: {}", ex.getMessage());
        }
        return topSelling;
    }

    /** Convierte una fila nativa/JPQL de agregación en un {@link TopProductDto}. */
    private TopProductDto mapTopProductRow(Object[] row) {
        Long productId = row[0] != null ? ((Number) row[0]).longValue() : 0L;
        String name = row[1] != null ? row[1].toString() : "";
        Long quantity = row[2] != null ? ((Number) row[2]).longValue() : 0L;
        BigDecimal revenue = row[3] != null ? toBigDecimal(row[3]) : BigDecimal.ZERO;

        return TopProductDto.builder()
                .productId(productId)
                .name(name)
                .unitsSold(quantity)
                .revenue(revenue)
                .build();
    }

    /** Normaliza valores numéricos heterogéneos provenientes de consultas JPA a {@link BigDecimal}. */
    private BigDecimal toBigDecimal(Object value) {
        return value instanceof BigDecimal decimal ? decimal : new BigDecimal(value.toString());
    }
}
