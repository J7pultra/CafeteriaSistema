package com.sistemacafe.config;

import com.sistemacafe.domain.enums.RoleType;
import com.sistemacafe.domain.model.Permission;
import com.sistemacafe.domain.model.Role;
import com.sistemacafe.domain.model.User;
import com.sistemacafe.domain.repository.PermissionRepository;
import com.sistemacafe.domain.repository.RoleRepository;
import com.sistemacafe.domain.repository.UserRepository;
import com.sistemacafe.security.PermissionConstants;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.CommandLineRunner;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

@Slf4j
@Component
public class DataInitializer implements CommandLineRunner {

    private final PermissionRepository permissionRepository;
    private final RoleRepository roleRepository;
    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;

    public DataInitializer(
            PermissionRepository permissionRepository,
            RoleRepository roleRepository,
            UserRepository userRepository,
            PasswordEncoder passwordEncoder) {
        this.permissionRepository = permissionRepository;
        this.roleRepository = roleRepository;
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
    }

    @Value("${app.security.admin.username:admin}")
    private String adminUsername;

    @Value("${app.security.admin.email:admin@sistemacafe.com}")
    private String adminEmail;

    @Value("${app.security.admin.password:admin123}")
    private String adminPassword;

    @Override
    @Transactional
    public void run(String... args) {
        log.info("Inicializando permisos granulares, roles y cuentas base en Sistema Café...");

        Map<String, Permission> permissions = seedPermissions();

        Role adminRole = upsertRoleWithPermissions(
                RoleType.ROLE_ADMIN.name(),
                "Administrador del sistema de cafetería",
                permissions.values()
        );

        Role baristaRole = upsertRoleWithPermissions(
                RoleType.ROLE_BARISTA.name(),
                "Barista y operador de pedidos y comandas",
                resolvePermissions(permissions, List.of(
                        PermissionConstants.PRODUCT_READ,
                        PermissionConstants.STOCK_ADJUST,
                        PermissionConstants.ORDER_READ,
                        PermissionConstants.ORDER_LIST,
                        PermissionConstants.ORDER_CREATE,
                        PermissionConstants.ORDER_STATUS_UPDATE,
                        PermissionConstants.ORDER_CANCEL,
                        PermissionConstants.CUSTOMER_READ,
                        PermissionConstants.CUSTOMER_LIST,
                        PermissionConstants.CUSTOMER_CREATE,
                        PermissionConstants.CUSTOMER_UPDATE,
                        PermissionConstants.AUDIT_WRITE,
                        PermissionConstants.ORG_STRUCTURE_PUBLIC,
                        PermissionConstants.ORG_STRUCTURE_OPERATION
                ))
        );

        upsertRoleWithPermissions(
                RoleType.ROLE_CUSTOMER.name(),
                "Cliente registrado en el programa de lealtad",
                resolvePermissions(permissions, List.of(
                        PermissionConstants.PRODUCT_READ,
                        PermissionConstants.ORDER_READ,
                        PermissionConstants.ORDER_CREATE,
                        PermissionConstants.CUSTOMER_READ,
                        PermissionConstants.ORG_STRUCTURE_PUBLIC
                ))
        );

        seedDefaultUsers(adminRole, baristaRole);

        log.info("Inicialización PBAC completada con {} permisos registrados. Catálogo y órdenes limpios.", permissions.size());
    }

    private Map<String, Permission> seedPermissions() {
        List<PermissionDefinition> catalog = List.of(
                new PermissionDefinition(PermissionConstants.PRODUCT_READ, "Consultar catálogo de productos", "PRODUCTS"),
                new PermissionDefinition(PermissionConstants.PRODUCT_CREATE, "Crear productos en catálogo", "PRODUCTS"),
                new PermissionDefinition(PermissionConstants.PRODUCT_UPDATE, "Actualizar productos en catálogo", "PRODUCTS"),
                new PermissionDefinition(PermissionConstants.PRODUCT_DELETE, "Desactivar productos del catálogo", "PRODUCTS"),
                new PermissionDefinition(PermissionConstants.STOCK_ADJUST, "Consultar alertas y ajustar inventario", "PRODUCTS"),
                new PermissionDefinition(PermissionConstants.ORDER_READ, "Consultar detalle e historial propio de órdenes", "ORDERS"),
                new PermissionDefinition(PermissionConstants.ORDER_LIST, "Listar tablero general de órdenes", "ORDERS"),
                new PermissionDefinition(PermissionConstants.ORDER_CREATE, "Crear órdenes y procesar checkout", "ORDERS"),
                new PermissionDefinition(PermissionConstants.ORDER_STATUS_UPDATE, "Actualizar estado operativo de órdenes", "ORDERS"),
                new PermissionDefinition(PermissionConstants.ORDER_CANCEL, "Cancelar órdenes activas y restituir stock", "ORDERS"),
                new PermissionDefinition(PermissionConstants.CUSTOMER_READ, "Consultar perfil de cliente", "CUSTOMERS"),
                new PermissionDefinition(PermissionConstants.CUSTOMER_LIST, "Listar y buscar en directorio de clientes", "CUSTOMERS"),
                new PermissionDefinition(PermissionConstants.CUSTOMER_CREATE, "Registrar clientes desde mostrador", "CUSTOMERS"),
                new PermissionDefinition(PermissionConstants.CUSTOMER_UPDATE, "Actualizar datos de clientes", "CUSTOMERS"),
                new PermissionDefinition(PermissionConstants.CUSTOMER_DELETE, "Desactivar clientes del sistema", "CUSTOMERS"),
                new PermissionDefinition(PermissionConstants.STAFF_BARISTA_MANAGE, "Listar y registrar cuentas de baristas", "USERS"),
                new PermissionDefinition(PermissionConstants.USER_MANAGE, "Activar o suspender cuentas operativas", "USERS"),
                new PermissionDefinition(PermissionConstants.DASHBOARD_VIEW, "Consultar métricas ejecutivas del negocio", "DASHBOARD"),
                new PermissionDefinition(PermissionConstants.AUDIT_READ, "Consultar bitácora inmutable de auditoría", "AUDIT"),
                new PermissionDefinition(PermissionConstants.AUDIT_WRITE, "Registrar eventos de auditoría e IA", "AUDIT"),
                new PermissionDefinition(PermissionConstants.ORG_STRUCTURE_PUBLIC, "Consultar estructura organizacional pública", "ORGANIZATION"),
                new PermissionDefinition(PermissionConstants.ORG_STRUCTURE_OPERATION, "Consultar organigrama operativo interno", "ORGANIZATION"),
                new PermissionDefinition(PermissionConstants.ORG_STRUCTURE_ADMIN, "Consultar estructura organizacional completa", "ORGANIZATION")
        );

        Map<String, Permission> persisted = new LinkedHashMap<>();
        for (PermissionDefinition definition : catalog) {
            Permission permission = permissionRepository.findByName(definition.name())
                    .orElseGet(() -> permissionRepository.save(Permission.builder()
                            .name(definition.name())
                            .description(definition.description())
                            .module(definition.module())
                            .build()));
            persisted.put(permission.getName(), permission);
        }
        return persisted;
    }

    private Collection<Permission> resolvePermissions(Map<String, Permission> registry, List<String> names) {
        return names.stream()
                .map(registry::get)
                .filter(java.util.Objects::nonNull)
                .collect(Collectors.toSet());
    }

    private Role upsertRoleWithPermissions(String roleName, String description, Collection<Permission> assignedPermissions) {
        Role role = roleRepository.findByName(roleName)
                .orElseGet(() -> Role.builder()
                        .name(roleName)
                        .description(description)
                        .build());

        if (role.getDescription() == null || role.getDescription().isBlank()) {
            role.setDescription(description);
        }
        assignedPermissions.forEach(role::addPermission);
        return roleRepository.save(role);
    }

    private void seedDefaultUsers(Role adminRole, Role baristaRole) {
        if (!userRepository.existsByUsername(adminUsername)) {
            userRepository.save(User.builder()
                    .username(adminUsername)
                    .email(adminEmail)
                    .password(passwordEncoder.encode(adminPassword))
                    .roles(Set.of(adminRole))
                    .enabled(true)
                    .build());
            log.info("Usuario administrador inicial '{}' configurado desde variables de entorno.", adminUsername);
        }

        if (!userRepository.existsByUsername("barista")) {
            userRepository.save(User.builder()
                    .username("barista")
                    .email("barista@sistemacafe.com")
                    .password(passwordEncoder.encode("barista123"))
                    .roles(Set.of(baristaRole))
                    .enabled(true)
                    .build());
            log.info("Usuario barista inicial 'barista' configurado para operaciones.");
        }
    }

    private record PermissionDefinition(String name, String description, String module) {
    }
}
