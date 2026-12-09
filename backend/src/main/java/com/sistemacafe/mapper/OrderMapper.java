package com.sistemacafe.mapper;

import com.sistemacafe.domain.model.Order;
import com.sistemacafe.domain.model.OrderItem;
import com.sistemacafe.dto.OrderItemResponseDto;
import com.sistemacafe.dto.OrderResponseDto;
import org.springframework.stereotype.Component;

import java.util.Collections;
import java.util.List;
import java.util.stream.Collectors;

/**
 * Mapper encargado de transformar pedidos {@link Order} y sus líneas {@link OrderItem}
 * en DTOs de respuesta enriquecidos con información del cliente y puntos de lealtad.
 */
@Component
public class OrderMapper {

    /**
     * Convierte un pedido completo junto con sus ítems, nivel de lealtad y puntos ganados al DTO de respuesta.
     *
     * @param order entidad de pedido persistida.
     * @return DTO de respuesta del pedido, o {@code null} si {@code order} es nulo.
     */
    public OrderResponseDto toResponseDto(Order order) {
        if (order == null) return null;

        // Paso 1: Transformar las líneas del pedido manejando colecciones nulas de forma segura
        List<OrderItemResponseDto> itemDtos = order.getItems() != null
                ? order.getItems().stream().map(this::toItemResponseDto).collect(Collectors.toList())
                : Collections.emptyList();

        // Paso 2: Resolver el nivel de fidelización del cliente (por defecto BRONZE para pedidos sin tier)
        String tier = "BRONZE";
        if (order.getCustomer() != null && order.getCustomer().getTier() != null) {
            tier = order.getCustomer().getTier().name();
        }

        // Paso 3: Calcular puntos ganados como parte entera del monto total del pedido
        int earnedPoints = order.getTotalAmount() != null ? order.getTotalAmount().intValue() : 0;

        return OrderResponseDto.builder()
                .id(order.getId())
                .orderNumber(order.getOrderNumber())
                .customerId(order.getCustomer() != null ? order.getCustomer().getId() : null)
                .customerName(order.getCustomer() != null ? order.getCustomer().getFullName() : null)
                .customerEmail(order.getCustomer() != null ? order.getCustomer().getEmail() : null)
                .customerTier(tier)
                .status(order.getStatus())
                .paymentMethod(order.getPaymentMethod())
                .subtotal(order.getSubtotal())
                .tax(order.getTax())
                .discount(order.getDiscount())
                .totalAmount(order.getTotalAmount())
                .loyaltyPointsEarned(earnedPoints)
                .notes(order.getNotes())
                .items(itemDtos)
                .createdAt(order.getCreatedAt())
                .updatedAt(order.getUpdatedAt())
                .build();
    }

    /**
     * Convierte una línea individual de pedido ({@link OrderItem}) en su DTO de respuesta.
     *
     * @param item línea de pedido con referencia al producto adquirido.
     * @return DTO con identificador, SKU, nombre, cantidad y montos de la línea.
     */
    public OrderItemResponseDto toItemResponseDto(OrderItem item) {
        if (item == null) return null;
        return OrderItemResponseDto.builder()
                .id(item.getId())
                .productId(item.getProduct() != null ? item.getProduct().getId() : null)
                .productSku(item.getProduct() != null ? item.getProduct().getSku() : null)
                .productName(item.getProduct() != null ? item.getProduct().getName() : null)
                .quantity(item.getQuantity())
                .unitPrice(item.getUnitPrice())
                .subtotalAmount(item.getSubtotalAmount())
                .build();
    }
}
