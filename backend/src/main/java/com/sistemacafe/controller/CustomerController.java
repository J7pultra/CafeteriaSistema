package com.sistemacafe.controller;

import com.sistemacafe.dto.CustomerRequestDto;
import com.sistemacafe.dto.CustomerResponseDto;
import com.sistemacafe.dto.common.ApiResponse;
import com.sistemacafe.dto.common.PagedResponse;
import com.sistemacafe.service.CustomerService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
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
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

import java.net.URI;

/**
 * Controlador REST para la gestión integral de clientes y programa de fidelización del Sistema Café.
 *
 * <p>Aplica doble capa de seguridad:
 * <ul>
 *   <li>Autorización basada en permisos granulares ({@code @PreAuthorize("hasAuthority(...)")}) para
 *       separar operaciones de consulta propia ({@code CUSTOMER_READ}) de administración de directorio
 *       ({@code CUSTOMER_LIST}, {@code CUSTOMER_CREATE}, {@code CUSTOMER_UPDATE}, {@code CUSTOMER_DELETE}).</li>
 *   <li>Protección anti-IDOR reforzada en {@code CustomerServiceImpl} sobre {@code /{id}} y {@code /email/{email}},
 *       además de exponer {@code /me} para auto-consulta segura sin exponer identificadores en la URL.</li>
 * </ul>
 */
@RestController
@RequestMapping("/api/v1/customers")
@RequiredArgsConstructor
@Tag(name = "Clientes", description = "Endpoints para la gestión integral de clientes del sistema de café")
public class CustomerController {

    private final CustomerService customerService;

    /**
     * Registra un nuevo cliente desde mostrador o panel administrativo con nivel inicial {@code BRONZE}.
     *
     * <p>Seguridad {@code @PreAuthorize("hasAuthority('CUSTOMER_CREATE')")}: reservado para baristas y administradores.
     *
     * @param requestDto datos validados del cliente a registrar
     * @return respuesta HTTP 201 Created con cabecera {@code Location} y DTO del cliente creado
     */
    @PostMapping
    @PreAuthorize("hasAuthority('CUSTOMER_CREATE')")
    @Operation(summary = "Crear nuevo cliente", description = "Registra un nuevo cliente con nivel inicial BRONZE y validación de correo único")
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "201", description = "Cliente creado exitosamente"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", description = "Validación fallida en campos de entrada"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "409", description = "Regla de negocio violada (correo ya existente)")
    })
    public ResponseEntity<ApiResponse<CustomerResponseDto>> createCustomer(@Valid @RequestBody CustomerRequestDto requestDto) {
        // Paso 1: Delegar la creación con validación de correo único y auditoría al servicio de clientes.
        CustomerResponseDto created = customerService.createCustomer(requestDto);
        // Paso 2: Construir URI canónica del recurso creado para la cabecera HTTP Location.
        URI location = ServletUriComponentsBuilder.fromCurrentRequest()
                .path("/{id}")
                .buildAndExpand(created.getId())
                .toUri();
        // Paso 3: Retornar HTTP 201 Created con el sobre ApiResponse estándar.
        return ResponseEntity.created(location).body(ApiResponse.created("Cliente creado exitosamente", created));
    }

    /**
     * Obtiene el perfil de cliente asociado al usuario JWT autenticado actualmente sin exponer
     * correos ni IDs en la ruta HTTP (diseño seguro anti-IDOR).
     *
     * <p>Seguridad {@code @PreAuthorize("hasAuthority('CUSTOMER_READ')")}: accesible para clientes
     * autenticados y personal autorizado.
     *
     * @return perfil de fidelidad y datos del cliente autenticado
     */
    @GetMapping("/me")
    @PreAuthorize("hasAuthority('CUSTOMER_READ')")
    @Operation(summary = "Obtener perfil propio del cliente autenticado", description = "Resuelve de forma segura la ficha de cliente del usuario JWT actual sin exponer correo en la URL")
    public ResponseEntity<ApiResponse<CustomerResponseDto>> getCurrentCustomerProfile() {
        // Resolver el cliente directamente a partir del email verificado en el SecurityContext actual.
        return ResponseEntity.ok(ApiResponse.ok("Perfil de cliente obtenido", customerService.getCurrentCustomerProfile()));
    }

    /**
     * Obtiene la ficha de un cliente por su identificador primario.
     *
     * <p>Seguridad {@code @PreAuthorize("hasAuthority('CUSTOMER_READ')")} combinada con validación anti-IDOR
     * en servicio: un cliente sin {@code CUSTOMER_LIST} solo puede consultar su propio registro.
     *
     * @param id identificador primario del cliente
     * @return perfil del cliente encontrado junto con su saldo de puntos
     */
    @GetMapping("/{id}")
    @PreAuthorize("hasAuthority('CUSTOMER_READ')")
    @Operation(summary = "Obtener cliente por ID", description = "Retorna el perfil completo del cliente y su saldo de puntos de fidelidad")
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "Cliente encontrado"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "Cliente no encontrado")
    })
    public ResponseEntity<ApiResponse<CustomerResponseDto>> getCustomerById(
            @Parameter(description = "ID del cliente", example = "1") @PathVariable Long id) {
        // Delegar búsqueda y verificación de propiedad anti-IDOR al servicio de clientes.
        return ResponseEntity.ok(ApiResponse.ok("Cliente encontrado", customerService.getCustomerById(id)));
    }

    /**
     * Busca un cliente por su correo electrónico único.
     *
     * <p>Seguridad {@code @PreAuthorize("hasAuthority('CUSTOMER_READ')")} con control anti-IDOR
     * en la capa de servicio para impedir enumeración de correos ajenos por clientes finales.
     *
     * @param email correo electrónico del cliente buscado
     * @return ficha del cliente coincidente
     */
    @GetMapping("/email/{email}")
    @PreAuthorize("hasAuthority('CUSTOMER_READ')")
    @Operation(summary = "Obtener cliente por correo", description = "Busca un cliente por su dirección de email única")
    public ResponseEntity<ApiResponse<CustomerResponseDto>> getCustomerByEmail(
            @Parameter(description = "Email del cliente") @PathVariable String email) {
        // Consultar cliente por correo aplicando verificación de propiedad o autoridad de staff.
        return ResponseEntity.ok(ApiResponse.ok("Cliente encontrado", customerService.getCustomerByEmail(email)));
    }

    /**
     * Lista de forma paginada todos los clientes activos registrados en el sistema.
     *
     * <p>Seguridad {@code @PreAuthorize("hasAuthority('CUSTOMER_LIST')")}: restringido al personal
     * operativo (baristas y administradores).
     *
     * @param pageable parámetros de paginación y ordenamiento (por defecto 20 registros ordenados por apellido)
     * @return respuesta paginada con clientes activos
     */
    @GetMapping
    @PreAuthorize("hasAuthority('CUSTOMER_LIST')")
    @Operation(summary = "Listar clientes paginados", description = "Retorna una página de clientes activos")
    public ResponseEntity<ApiResponse<PagedResponse<CustomerResponseDto>>> getAllCustomers(
            @PageableDefault(size = 20, sort = "lastName", direction = Sort.Direction.ASC) Pageable pageable) {
        // Paso 1: Obtener la página de clientes activos desde el servicio.
        Page<CustomerResponseDto> page = customerService.getAllCustomers(pageable);
        // Paso 2: Convertir a respuesta paginada uniforme.
        return ResponseEntity.ok(ApiResponse.fromPage("Listado de clientes obtenido", page));
    }

    /**
     * Filtra clientes activos por coincidencia parcial en nombre, apellido o correo electrónico.
     *
     * <p>Seguridad {@code @PreAuthorize("hasAuthority('CUSTOMER_LIST')")}: restringido a personal autorizado.
     *
     * @param query cadena de búsqueda ingresada por el operador
     * @param pageable configuración de paginación
     * @return página de coincidencias encontradas
     */
    @GetMapping("/search")
    @PreAuthorize("hasAuthority('CUSTOMER_LIST')")
    @Operation(summary = "Buscar clientes por coincidencia", description = "Filtra clientes por coincidencia en nombre, apellido o correo")
    public ResponseEntity<ApiResponse<PagedResponse<CustomerResponseDto>>> searchCustomers(
            @Parameter(description = "Término de búsqueda", example = "Valdez") @RequestParam String query,
            @PageableDefault(size = 20) Pageable pageable) {
        // Paso 1: Ejecutar búsqueda tolerante a mayúsculas/minúsculas sobre el directorio de clientes.
        Page<CustomerResponseDto> page = customerService.searchCustomers(query, pageable);
        // Paso 2: Empaquetar resultados paginados con metadatos de trazabilidad.
        return ResponseEntity.ok(ApiResponse.fromPage("Búsqueda de clientes completada", page));
    }

    /**
     * Actualiza los datos personales y de contacto de un cliente existente.
     *
     * <p>Seguridad {@code @PreAuthorize("hasAuthority('CUSTOMER_UPDATE')")}: habilitado para baristas
     * y administradores; la operación queda auditada mediante {@code @Audited}.
     *
     * @param id identificador del cliente a actualizar
     * @param requestDto nuevos datos validados del cliente
     * @return DTO actualizado del cliente
     */
    @PutMapping("/{id}")
    @PreAuthorize("hasAuthority('CUSTOMER_UPDATE')")
    @Operation(summary = "Actualizar datos de cliente", description = "Modifica los datos personales y de contacto de un cliente existente")
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "Cliente actualizado correctamente"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", description = "Datos de entrada no válidos"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "Cliente no encontrado"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "409", description = "Conflicto por email duplicado")
    })
    public ResponseEntity<ApiResponse<CustomerResponseDto>> updateCustomer(
            @PathVariable Long id,
            @Valid @RequestBody CustomerRequestDto requestDto) {
        // Validar unicidad de correo y persistir la actualización del cliente.
        return ResponseEntity.ok(ApiResponse.ok("Cliente actualizado correctamente", customerService.updateCustomer(id, requestDto)));
    }

    /**
     * Desactiva lógicamente a un cliente ({@code active = false}) preservando la integridad
     * referencial de su historial de órdenes.
     *
     * <p>Seguridad {@code @PreAuthorize("hasAuthority('CUSTOMER_DELETE')")}: restringido a administradores.
     *
     * @param id identificador del cliente a desactivar
     * @return confirmación vacía con estado HTTP 200 OK
     */
    @DeleteMapping("/{id}")
    @PreAuthorize("hasAuthority('CUSTOMER_DELETE')")
    @Operation(summary = "Desactivar cliente", description = "Desactiva lógicamente el cliente para preservar el historial de órdenes")
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "Cliente desactivado exitosamente"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "Cliente no encontrado")
    })
    public ResponseEntity<ApiResponse<Void>> deactivateCustomer(@PathVariable Long id) {
        // Ejecutar desactivación lógica auditada sin eliminar registros históricos.
        customerService.deactivateCustomer(id);
        return ResponseEntity.ok(ApiResponse.ok("Cliente desactivado exitosamente", null));
    }
}
