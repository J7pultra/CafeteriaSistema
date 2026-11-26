package com.sistemacafe.service;

import com.sistemacafe.domain.enums.OrderStatus;
import com.sistemacafe.dto.GuestCheckoutRequestDto;
import com.sistemacafe.dto.OrderCreateRequestDto;
import com.sistemacafe.dto.OrderResponseDto;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;

/**
 * Contrato de servicios para la creación, consulta, flujo de estados y cancelación de órdenes.
 */
public interface OrderService {

    /**
     * Crea una orden para un cliente activo, descuenta inventario y acredita puntos de lealtad.
     *
     * @param requestDto detalle de la orden, método de pago e ítems solicitados
     * @return orden creada con totales e impuestos calculados
     */
    OrderResponseDto createOrder(OrderCreateRequestDto requestDto);

    /**
     * Procesa un checkout resolviendo o creando la ficha de cliente por correo antes de generar la orden.
     *
     * @param dto datos del comprador y líneas de pedido
     * @return orden creada asociada al cliente resuelto
     */
    OrderResponseDto processGuestCheckout(GuestCheckoutRequestDto dto);

    /**
     * Obtiene una orden a partir de su identificador numérico.
     *
     * @param id identificador de la orden
     * @return orden encontrada
     */
    OrderResponseDto getOrderById(Long id);

    /**
     * Obtiene una orden a partir de su código de seguimiento.
     *
     * @param orderNumber número único de la orden
     * @return orden encontrada
     */
    OrderResponseDto getOrderByOrderNumber(String orderNumber);

    /**
     * Lista órdenes paginadas, con filtrado opcional por estado.
     *
     * @param status estado opcional de la orden; si es nulo devuelve todas
     * @param pageable configuración de paginación
     * @return página de órdenes
     */
    Page<OrderResponseDto> getAllOrders(OrderStatus status, Pageable pageable);

    /**
     * Lista de forma paginada las órdenes pertenecientes al cliente autenticado actual.
     *
     * @param pageable configuración de paginación
     * @return página de órdenes del cliente autenticado
     */
    Page<OrderResponseDto> getCurrentCustomerOrders(Pageable pageable);

    /**
     * Lista de forma paginada las órdenes pertenecientes a un cliente específico.
     *
     * @param customerId identificador del cliente
     * @param pageable configuración de paginación
     * @return página de órdenes del cliente
     */
    Page<OrderResponseDto> getOrdersByCustomer(Long customerId, Pageable pageable);

    /**
     * Avanza o cambia el estado de una orden validando el flujo permitido en cafetería.
     *
     * @param id identificador de la orden
     * @param newStatus nuevo estado destino
     * @return orden con el estado actualizado
     */
    OrderResponseDto updateOrderStatus(Long id, OrderStatus newStatus);

    /**
     * Cancela una orden no entregada y restituye el stock de sus productos al inventario.
     *
     * @param id identificador de la orden a cancelar
     * @return orden en estado cancelado
     */
    OrderResponseDto cancelOrder(Long id);
}
