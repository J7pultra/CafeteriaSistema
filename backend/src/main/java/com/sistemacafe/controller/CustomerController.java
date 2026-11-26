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

@RestController
@RequestMapping("/api/v1/customers")
@RequiredArgsConstructor
@Tag(name = "Clientes", description = "Endpoints para la gestión integral de clientes del sistema de café")
public class CustomerController {

    private final CustomerService customerService;

    @PostMapping
    @PreAuthorize("hasAuthority('CUSTOMER_CREATE')")
    @Operation(summary = "Crear nuevo cliente", description = "Registra un nuevo cliente con nivel inicial BRONZE y validación de correo único")
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "201", description = "Cliente creado exitosamente"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", description = "Validación fallida en campos de entrada"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "409", description = "Regla de negocio violada (correo ya existente)")
    })
    public ResponseEntity<ApiResponse<CustomerResponseDto>> createCustomer(@Valid @RequestBody CustomerRequestDto requestDto) {
        CustomerResponseDto created = customerService.createCustomer(requestDto);
        URI location = ServletUriComponentsBuilder.fromCurrentRequest()
                .path("/{id}")
                .buildAndExpand(created.getId())
                .toUri();
        return ResponseEntity.created(location).body(ApiResponse.created("Cliente creado exitosamente", created));
    }

    @GetMapping("/me")
    @PreAuthorize("hasAuthority('CUSTOMER_READ')")
    @Operation(summary = "Obtener perfil propio del cliente autenticado", description = "Resuelve de forma segura la ficha de cliente del usuario JWT actual sin exponer correo en la URL")
    public ResponseEntity<ApiResponse<CustomerResponseDto>> getCurrentCustomerProfile() {
        return ResponseEntity.ok(ApiResponse.ok("Perfil de cliente obtenido", customerService.getCurrentCustomerProfile()));
    }

    @GetMapping("/{id}")
    @PreAuthorize("hasAuthority('CUSTOMER_READ')")
    @Operation(summary = "Obtener cliente por ID", description = "Retorna el perfil completo del cliente y su saldo de puntos de fidelidad")
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "Cliente encontrado"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "Cliente no encontrado")
    })
    public ResponseEntity<ApiResponse<CustomerResponseDto>> getCustomerById(
            @Parameter(description = "ID del cliente", example = "1") @PathVariable Long id) {
        return ResponseEntity.ok(ApiResponse.ok("Cliente encontrado", customerService.getCustomerById(id)));
    }

    @GetMapping("/email/{email}")
    @PreAuthorize("hasAuthority('CUSTOMER_READ')")
    @Operation(summary = "Obtener cliente por correo", description = "Busca un cliente por su dirección de email única")
    public ResponseEntity<ApiResponse<CustomerResponseDto>> getCustomerByEmail(
            @Parameter(description = "Email del cliente") @PathVariable String email) {
        return ResponseEntity.ok(ApiResponse.ok("Cliente encontrado", customerService.getCustomerByEmail(email)));
    }

    @GetMapping
    @PreAuthorize("hasAuthority('CUSTOMER_LIST')")
    @Operation(summary = "Listar clientes paginados", description = "Retorna una página de clientes activos")
    public ResponseEntity<ApiResponse<PagedResponse<CustomerResponseDto>>> getAllCustomers(
            @PageableDefault(size = 20, sort = "lastName", direction = Sort.Direction.ASC) Pageable pageable) {
        Page<CustomerResponseDto> page = customerService.getAllCustomers(pageable);
        return ResponseEntity.ok(ApiResponse.fromPage("Listado de clientes obtenido", page));
    }

    @GetMapping("/search")
    @PreAuthorize("hasAuthority('CUSTOMER_LIST')")
    @Operation(summary = "Buscar clientes por coincidencia", description = "Filtra clientes por coincidencia en nombre, apellido o correo")
    public ResponseEntity<ApiResponse<PagedResponse<CustomerResponseDto>>> searchCustomers(
            @Parameter(description = "Término de búsqueda", example = "Valdez") @RequestParam String query,
            @PageableDefault(size = 20) Pageable pageable) {
        Page<CustomerResponseDto> page = customerService.searchCustomers(query, pageable);
        return ResponseEntity.ok(ApiResponse.fromPage("Búsqueda de clientes completada", page));
    }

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
        return ResponseEntity.ok(ApiResponse.ok("Cliente actualizado correctamente", customerService.updateCustomer(id, requestDto)));
    }

    @DeleteMapping("/{id}")
    @PreAuthorize("hasAuthority('CUSTOMER_DELETE')")
    @Operation(summary = "Desactivar cliente", description = "Desactiva lógicamente el cliente para preservar el historial de órdenes")
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "Cliente desactivado exitosamente"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "Cliente no encontrado")
    })
    public ResponseEntity<ApiResponse<Void>> deactivateCustomer(@PathVariable Long id) {
        customerService.deactivateCustomer(id);
        return ResponseEntity.ok(ApiResponse.ok("Cliente desactivado exitosamente", null));
    }
}
