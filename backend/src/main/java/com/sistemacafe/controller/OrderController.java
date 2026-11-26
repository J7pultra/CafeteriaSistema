package com.sistemacafe.controller;

import com.sistemacafe.domain.enums.OrderStatus;
import com.sistemacafe.dto.GuestCheckoutRequestDto;
import com.sistemacafe.dto.OrderCreateRequestDto;
import com.sistemacafe.dto.OrderResponseDto;
import com.sistemacafe.dto.OrderStatusUpdateDto;
import com.sistemacafe.dto.common.ApiResponse;
import com.sistemacafe.dto.common.PagedResponse;
import com.sistemacafe.service.OrderService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

import java.net.URI;

@RestController
@RequestMapping("/api/v1/orders")
@RequiredArgsConstructor
@Tag(name = "Órdenes", description = "Endpoints para la creación transaccional, consulta y gestión de pedidos de café")
public class OrderController {

    private final OrderService orderService;

    @PostMapping("/checkout")
    @PreAuthorize("hasAuthority('ORDER_CREATE')")
    @Operation(summary = "Checkout de compra para cuenta autenticada", description = "Procesa pedidos de usuarios autenticados y crea automáticamente su perfil de fidelización si es su primera compra")
    public ResponseEntity<ApiResponse<OrderResponseDto>> guestCheckout(@Valid @RequestBody GuestCheckoutRequestDto requestDto) {
        OrderResponseDto created = orderService.processGuestCheckout(requestDto);
        URI location = ServletUriComponentsBuilder.fromCurrentRequest()
                .path("/{id}")
                .buildAndExpand(created.getId())
                .toUri();
        return ResponseEntity.created(location).body(ApiResponse.created("Orden procesada exitosamente", created));
    }

    @PostMapping
    @PreAuthorize("hasAuthority('ORDER_CREATE')")
    @Operation(summary = "Crear nueva orden de compra", description = "Genera un pedido con descuento atómico de stock, cálculo de impuestos y puntos de fidelidad")
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "201", description = "Orden creada exitosamente"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", description = "Datos de orden no válidos"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "422", description = "Stock insuficiente o cliente/producto inactivo")
    })
    public ResponseEntity<ApiResponse<OrderResponseDto>> createOrder(@Valid @RequestBody OrderCreateRequestDto requestDto) {
        OrderResponseDto created = orderService.createOrder(requestDto);
        URI location = ServletUriComponentsBuilder.fromCurrentRequest()
                .path("/{id}")
                .buildAndExpand(created.getId())
                .toUri();
        return ResponseEntity.created(location).body(ApiResponse.created("Orden creada exitosamente", created));
    }

    @GetMapping("/my-orders")
    @PreAuthorize("hasAuthority('ORDER_READ')")
    @Operation(summary = "Listar mis órdenes propias", description = "Retorna el historial de pedidos del usuario autenticado sin exponer IDs ni correos en la URL")
    public ResponseEntity<ApiResponse<PagedResponse<OrderResponseDto>>> getMyOrders(
            @PageableDefault(size = 20, sort = "createdAt", direction = Sort.Direction.DESC) Pageable pageable) {
        Page<OrderResponseDto> page = orderService.getCurrentCustomerOrders(pageable);
        return ResponseEntity.ok(ApiResponse.fromPage("Historial de pedidos obtenido", page));
    }

    @GetMapping("/{id}")
    @PreAuthorize("hasAuthority('ORDER_READ')")
    @Operation(summary = "Obtener orden por ID", description = "Recupera la orden y el desglose de todos sus items")
    public ResponseEntity<ApiResponse<OrderResponseDto>> getOrderById(@PathVariable Long id) {
        return ResponseEntity.ok(ApiResponse.ok("Orden encontrada", orderService.getOrderById(id)));
    }

    @GetMapping("/number/{orderNumber}")
    @PreAuthorize("hasAuthority('ORDER_READ')")
    @Operation(summary = "Obtener orden por número de pedido", description = "Búsqueda por código de tracking único (ej. ORD-8F3A29B1)")
    public ResponseEntity<ApiResponse<OrderResponseDto>> getOrderByNumber(@PathVariable String orderNumber) {
        return ResponseEntity.ok(ApiResponse.ok("Orden encontrada", orderService.getOrderByOrderNumber(orderNumber)));
    }

    @GetMapping
    @PreAuthorize("hasAuthority('ORDER_LIST')")
    @Operation(summary = "Listar órdenes paginadas", description = "Consulta todas las órdenes con filtro opcional por estado")
    public ResponseEntity<ApiResponse<PagedResponse<OrderResponseDto>>> getAllOrders(
            @RequestParam(required = false) OrderStatus status,
            @PageableDefault(size = 20, sort = "createdAt", direction = Sort.Direction.DESC) Pageable pageable) {
        Page<OrderResponseDto> page = orderService.getAllOrders(status, pageable);
        return ResponseEntity.ok(ApiResponse.fromPage("Órdenes listadas exitosamente", page));
    }

    @GetMapping("/customer/{customerId}")
    @PreAuthorize("hasAuthority('ORDER_READ')")
    @Operation(summary = "Listar órdenes de un cliente", description = "Historial de pedidos efectuados por un cliente específico")
    public ResponseEntity<ApiResponse<PagedResponse<OrderResponseDto>>> getOrdersByCustomer(
            @PathVariable Long customerId,
            @PageableDefault(size = 20, sort = "createdAt", direction = Sort.Direction.DESC) Pageable pageable) {
        Page<OrderResponseDto> page = orderService.getOrdersByCustomer(customerId, pageable);
        return ResponseEntity.ok(ApiResponse.fromPage("Historial de órdenes del cliente obtenido", page));
    }

    @PatchMapping("/{id}/status")
    @PreAuthorize("hasAuthority('ORDER_STATUS_UPDATE')")
    @Operation(summary = "Actualizar estado de orden", description = "Modifica el ciclo de vida del pedido (EN_PREPARACION, LISTO, ENTREGADO, etc.)")
    public ResponseEntity<ApiResponse<OrderResponseDto>> updateOrderStatus(
            @PathVariable Long id,
            @Valid @RequestBody OrderStatusUpdateDto statusUpdateDto) {
        return ResponseEntity.ok(ApiResponse.ok(
                "Estado de orden actualizado exitosamente",
                orderService.updateOrderStatus(id, statusUpdateDto.getStatus())
        ));
    }

    @PostMapping("/{id}/cancel")
    @PreAuthorize("hasAuthority('ORDER_CANCEL')")
    @Operation(summary = "Cancelar orden", description = "Cancela una orden activa y devuelve automáticamente el stock reservado al inventario")
    public ResponseEntity<ApiResponse<OrderResponseDto>> cancelOrder(@PathVariable Long id) {
        return ResponseEntity.ok(ApiResponse.ok("Orden cancelada exitosamente", orderService.cancelOrder(id)));
    }
}
