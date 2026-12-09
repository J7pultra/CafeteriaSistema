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

/**
 * Controlador REST para la gestión del ciclo de vida completo de órdenes de compra:
 * checkout autenticado, creación transaccional, consulta de historial, cambio de estado operativo
 * y cancelación con restitución automática de stock.
 *
 * <p>Combina permisos granulares PBAC en {@code @PreAuthorize} con controles anti-IDOR aplicados
 * en {@code OrderServiceImpl} para garantizar que los clientes solo operen sobre sus propias órdenes.
 */
@RestController
@RequestMapping("/api/v1/orders")
@RequiredArgsConstructor
@Tag(name = "Órdenes", description = "Endpoints para la creación transaccional, consulta y gestión de pedidos de café")
public class OrderController {

    private final OrderService orderService;

    /**
     * Procesa un checkout de compra para el usuario autenticado, resolviendo o creando automáticamente
     * su ficha de cliente vinculada al correo del JWT para impedir suplantación en checkout.
     *
     * <p>Seguridad {@code @PreAuthorize("hasAuthority('ORDER_CREATE')")}: accesible a clientes, baristas y admins.
     *
     * @param requestDto DTO validado con ítems, método de pago y notas de entrega/preparación
     * @return respuesta HTTP 201 Created con cabecera {@code Location} y detalle de la orden generada
     */
    @PostMapping("/checkout")
    @PreAuthorize("hasAuthority('ORDER_CREATE')")
    @Operation(summary = "Checkout de compra para cuenta autenticada", description = "Procesa pedidos de usuarios autenticados y crea automáticamente su perfil de fidelización si es su primera compra")
    public ResponseEntity<ApiResponse<OrderResponseDto>> guestCheckout(@Valid @RequestBody GuestCheckoutRequestDto requestDto) {
        // Paso 1: Ejecutar checkout atómico en servicio (descuento de stock, cálculo fiscal y puntos).
        OrderResponseDto created = orderService.processGuestCheckout(requestDto);
        // Paso 2: Generar URI del recurso creado para cabecera Location y devolver HTTP 201.
        URI location = ServletUriComponentsBuilder.fromCurrentRequest()
                .path("/{id}")
                .buildAndExpand(created.getId())
                .toUri();
        return ResponseEntity.created(location).body(ApiResponse.created("Orden procesada exitosamente", created));
    }

    /**
     * Crea una nueva orden explícita para un {@code customerId} indicado, aplicando validación anti-IDOR
     * para evitar que un cliente final cree pedidos a nombre de otro cliente.
     *
     * <p>Seguridad {@code @PreAuthorize("hasAuthority('ORDER_CREATE')")}: habilitado para clientes, baristas y admins.
     *
     * @param requestDto DTO validado con cliente objetivo, ítems solicitados y método de pago
     * @return respuesta HTTP 201 Created con la orden persistida y su desglose económico
     */
    @PostMapping
    @PreAuthorize("hasAuthority('ORDER_CREATE')")
    @Operation(summary = "Crear nueva orden de compra", description = "Genera un pedido con descuento atómico de stock, cálculo de impuestos y puntos de fidelidad")
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "201", description = "Orden creada exitosamente"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", description = "Datos de orden no válidos"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "422", description = "Stock insuficiente o cliente/producto inactivo")
    })
    public ResponseEntity<ApiResponse<OrderResponseDto>> createOrder(@Valid @RequestBody OrderCreateRequestDto requestDto) {
        // Paso 1: Delegar creación transaccional, descuento de stock y auditoría al servicio de órdenes.
        OrderResponseDto created = orderService.createOrder(requestDto);
        // Paso 2: Construir cabecera Location con el ID generado y responder HTTP 201 Created.
        URI location = ServletUriComponentsBuilder.fromCurrentRequest()
                .path("/{id}")
                .buildAndExpand(created.getId())
                .toUri();
        return ResponseEntity.created(location).body(ApiResponse.created("Orden creada exitosamente", created));
    }

    /**
     * Retorna el historial paginado de pedidos pertenecientes al cliente autenticado actual
     * sin exponer identificadores ni correos en la URL (endpoint seguro anti-IDOR).
     *
     * <p>Seguridad {@code @PreAuthorize("hasAuthority('ORDER_READ')")}: disponible para todos los roles con lectura de órdenes.
     *
     * @param pageable configuración de paginación (20 elementos por defecto, más recientes primero)
     * @return página de órdenes propias del usuario actual
     */
    @GetMapping("/my-orders")
    @PreAuthorize("hasAuthority('ORDER_READ')")
    @Operation(summary = "Listar mis órdenes propias", description = "Retorna el historial de pedidos del usuario autenticado sin exponer IDs ni correos en la URL")
    public ResponseEntity<ApiResponse<PagedResponse<OrderResponseDto>>> getMyOrders(
            @PageableDefault(size = 20, sort = "createdAt", direction = Sort.Direction.DESC) Pageable pageable) {
        // Paso 1: Consultar órdenes ligadas al correo del principal autenticado.
        Page<OrderResponseDto> page = orderService.getCurrentCustomerOrders(pageable);
        // Paso 2: Empaquetar la página en ApiResponse/PagedResponse.
        return ResponseEntity.ok(ApiResponse.fromPage("Historial de pedidos obtenido", page));
    }

    /**
     * Consulta una orden específica por su ID primario, sujeta a verificación anti-IDOR
     * (propietario de la orden o personal con permiso {@code ORDER_LIST}).
     *
     * <p>Seguridad {@code @PreAuthorize("hasAuthority('ORDER_READ')")}: acceso condicionado a propiedad o staff.
     *
     * @param id identificador único de la orden
     * @return DTO completo de la orden con detalle de ítems
     */
    @GetMapping("/{id}")
    @PreAuthorize("hasAuthority('ORDER_READ')")
    @Operation(summary = "Obtener orden por ID", description = "Recupera la orden y el desglose de todos sus items")
    public ResponseEntity<ApiResponse<OrderResponseDto>> getOrderById(@PathVariable Long id) {
        // Recuperar orden y verificar propiedad anti-IDOR dentro de OrderServiceImpl.
        return ResponseEntity.ok(ApiResponse.ok("Orden encontrada", orderService.getOrderById(id)));
    }

    /**
     * Consulta una orden mediante su código único de seguimiento (ej. {@code ORD-8F3A29B1}),
     * aplicando validación anti-IDOR contra el propietario de la orden.
     *
     * <p>Seguridad {@code @PreAuthorize("hasAuthority('ORDER_READ')")}: requiere ser titular de la orden o staff.
     *
     * @param orderNumber código de tracking público de la orden
     * @return detalle de la orden encontrada
     */
    @GetMapping("/number/{orderNumber}")
    @PreAuthorize("hasAuthority('ORDER_READ')")
    @Operation(summary = "Obtener orden por número de pedido", description = "Búsqueda por código de tracking único (ej. ORD-8F3A29B1)")
    public ResponseEntity<ApiResponse<OrderResponseDto>> getOrderByNumber(@PathVariable String orderNumber) {
        // Buscar por código de tracking y validar acceso legítimo del solicitante.
        return ResponseEntity.ok(ApiResponse.ok("Orden encontrada", orderService.getOrderByOrderNumber(orderNumber)));
    }

    /**
     * Lista el tablero general de órdenes del sistema con filtro opcional por estado operativo.
     *
     * <p>Seguridad {@code @PreAuthorize("hasAuthority('ORDER_LIST')")}: restringido exclusivamente a
     * baristas y administradores para gestión de comandas.
     *
     * @param status estado opcional para filtrar ({@code PENDING}, {@code PREPARING}, {@code READY}, etc.)
     * @param pageable configuración de paginación y ordenamiento descendente por fecha
     * @return página filtrada de órdenes del establecimiento
     */
    @GetMapping
    @PreAuthorize("hasAuthority('ORDER_LIST')")
    @Operation(summary = "Listar órdenes paginadas", description = "Consulta todas las órdenes con filtro opcional por estado")
    public ResponseEntity<ApiResponse<PagedResponse<OrderResponseDto>>> getAllOrders(
            @RequestParam(required = false) OrderStatus status,
            @PageableDefault(size = 20, sort = "createdAt", direction = Sort.Direction.DESC) Pageable pageable) {
        // Paso 1: Obtener listado global filtrado por estado (si se proporciona).
        Page<OrderResponseDto> page = orderService.getAllOrders(status, pageable);
        // Paso 2: Retornar página estandarizada.
        return ResponseEntity.ok(ApiResponse.fromPage("Órdenes listadas exitosamente", page));
    }

    /**
     * Consulta el historial paginado de pedidos de un cliente determinado, validando en servicio
     * que el solicitante sea ese mismo cliente o pertenezca al staff ({@code ORDER_LIST}).
     *
     * <p>Seguridad {@code @PreAuthorize("hasAuthority('ORDER_READ')")}: protegido contra IDOR en {@code OrderServiceImpl}.
     *
     * @param customerId identificador del cliente propietario de las órdenes
     * @param pageable configuración de paginación
     * @return página de órdenes pertenecientes al cliente indicado
     */
    @GetMapping("/customer/{customerId}")
    @PreAuthorize("hasAuthority('ORDER_READ')")
    @Operation(summary = "Listar órdenes de un cliente", description = "Historial de pedidos efectuados por un cliente específico")
    public ResponseEntity<ApiResponse<PagedResponse<OrderResponseDto>>> getOrdersByCustomer(
            @PathVariable Long customerId,
            @PageableDefault(size = 20, sort = "createdAt", direction = Sort.Direction.DESC) Pageable pageable) {
        // Paso 1: Verificar existencia del cliente, validar regla anti-IDOR y consultar sus órdenes.
        Page<OrderResponseDto> page = orderService.getOrdersByCustomer(customerId, pageable);
        // Paso 2: Envolver el resultado en PagedResponse dentro de ApiResponse.
        return ResponseEntity.ok(ApiResponse.fromPage("Historial de órdenes del cliente obtenido", page));
    }

    /**
     * Transiciona el estado operativo de una orden siguiendo la máquina de estados permitida.
     *
     * <p>Seguridad {@code @PreAuthorize("hasAuthority('ORDER_STATUS_UPDATE')")}: reservado para baristas
     * y administradores encargados del flujo de preparación y entrega.
     *
     * @param id identificador de la orden
     * @param statusUpdateDto DTO validado con el estado destino ({@link OrderStatus})
     * @return DTO actualizado de la orden tras persistir el nuevo estado
     */
    @PatchMapping("/{id}/status")
    @PreAuthorize("hasAuthority('ORDER_STATUS_UPDATE')")
    @Operation(summary = "Actualizar estado de orden", description = "Modifica el ciclo de vida del pedido (EN_PREPARACION, LISTO, ENTREGADO, etc.)")
    public ResponseEntity<ApiResponse<OrderResponseDto>> updateOrderStatus(
            @PathVariable Long id,
            @Valid @RequestBody OrderStatusUpdateDto statusUpdateDto) {
        // Validar transición permitida, actualizar estado, invalidar caché y registrar auditoría.
        return ResponseEntity.ok(ApiResponse.ok(
                "Estado de orden actualizado exitosamente",
                orderService.updateOrderStatus(id, statusUpdateDto.getStatus())
        ));
    }

    /**
     * Cancela una orden activa restituyendo el stock reservado de cada producto y revirtiendo puntos otorgados.
     *
     * <p>Seguridad {@code @PreAuthorize("hasAuthority('ORDER_CANCEL')")}: habilitado para personal operativo
     * autorizado (y protegido también contra acceso indebido mediante verificación de propiedad/staff).
     *
     * @param id identificador de la orden a cancelar
     * @return DTO actualizado de la orden en estado {@code CANCELLED}
     */
    @PostMapping("/{id}/cancel")
    @PreAuthorize("hasAuthority('ORDER_CANCEL')")
    @Operation(summary = "Cancelar orden", description = "Cancela una orden activa y devuelve automáticamente el stock reservado al inventario")
    public ResponseEntity<ApiResponse<OrderResponseDto>> cancelOrder(@PathVariable Long id) {
        // Ejecutar cancelación atómica con restitución de inventario, sincronización de versión Redis y auditoría.
        return ResponseEntity.ok(ApiResponse.ok("Orden cancelada exitosamente", orderService.cancelOrder(id)));
    }
}
