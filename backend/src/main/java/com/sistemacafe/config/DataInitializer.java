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

/**
 * Inicializador idempotente de arranque ({@link CommandLineRunner}) que garantiza la presencia
 * del catálogo completo de permisos granulares PBAC, los roles de negocio ({@code ROLE_ADMIN},
 * {@code ROLE_BARISTA}, {@code ROLE_CUSTOMER}) y las cuentas operativas iniciales del sistema.
 *
 * <p>Se ejecuta automáticamente tras levantar el contexto Spring en una única transacción.
 * Al verificar existencia previa por nombre de permiso, rol y usuario, es seguro para reinicios
 * repetidos sin duplicar registros ni sobrescribir datos de catálogo o pedidos existentes.
 */
@Slf4j
@Component
public class DataInitializer implements CommandLineRunner {

    private final PermissionRepository permissionRepository;
    private final RoleRepository roleRepository;
    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;

    /**
     * Construye el inicializador inyectando los repositorios de seguridad y el codificador BCrypt.
     *
     * @param permissionRepository repositorio JPA de permisos granulares
     * @param roleRepository repositorio JPA de roles del sistema
     * @param userRepository repositorio JPA de cuentas de usuario
     * @param passwordEncoder codificador de contraseñas utilizado para hashear credenciales iniciales
     */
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

    /** Nombre de usuario del administrador inicial configurable mediante propiedades o entorno. */
    @Value("${app.security.admin.username:admin}")
    private String adminUsername;

    /** Correo electrónico del administrador inicial configurable mediante propiedades o entorno. */
    @Value("${app.security.admin.email:admin@sistemacafe.com}")
    private String adminEmail;

    /** Contraseña en claro temporal leída de configuración y almacenada únicamente como hash BCrypt. */
    @Value("${app.security.admin.password:admin123}")
    private String adminPassword;

    /**
     * Ejecuta la siembra transaccional e idempotente de permisos, roles y usuarios base al arrancar la aplicación.
     *
     * @param args argumentos de línea de comandos recibidos por Spring Boot
     */
    @Override
    @Transactional
    public void run(String... args) {
        log.info("Inicializando permisos granulares, roles y cuentas base en Sistema Café...");

        // Paso 1: Asegurar la existencia de todos los permisos PBAC declarados en PermissionConstants.
        Map<String, Permission> permissions = seedPermissions();

        // Paso 2: Crear o actualizar ROLE_ADMIN otorgándole la totalidad de permisos del catálogo.
        Role adminRole = upsertRoleWithPermissions(
                RoleType.ROLE_ADMIN.name(),
                "Administrador del sistema de cafetería",
                permissions.values()
        );

        // Paso 3: Crear o actualizar ROLE_BARISTA con permisos operativos de tienda, órdenes, clientes y auditoría IA.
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

        // Paso 4: Crear o actualizar ROLE_CUSTOMER limitado al catálogo, sus órdenes, su perfil y estructura pública.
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

        // Paso 5: Sembrar cuentas iniciales de administrador y barista si aún no existen en base de datos.
        seedDefaultUsers(adminRole, baristaRole);

        log.info("Inicialización PBAC completada con {} permisos registrados. Catálogo y órdenes limpios.", permissions.size());
    }

    /**
     * Registra de manera idempotente cada permiso granular agrupado por módulo funcional.
     *
     * @return mapa indexado por nombre de permiso hacia su entidad {@link Permission} persistida
     */
    private Map<String, Permission> seedPermissions() {
        // Paso 1: Declarar el catálogo maestro de permisos alineado con las expresiones @PreAuthorize.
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

        // Paso 2: Consultar cada permiso por nombre y crearlo únicamente si todavía no existe en BD.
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

    /**
     * Resuelve un subconjunto de entidades {@link Permission} a partir de sus nombres simbólicos.
     *
     * @param registry mapa maestro de permisos sembrados
     * @param names lista de constantes de permisos requeridos por el rol
     * @return colección filtrada de entidades {@link Permission} encontradas
     */
    private Collection<Permission> resolvePermissions(Map<String, Permission> registry, List<String> names) {
        return names.stream()
                .map(registry::get)
                .filter(java.util.Objects::nonNull)
                .collect(Collectors.toSet());
    }

    /**
     * Busca un rol por nombre o lo crea si no existe, asegurando la asociación de todos
     * sus permisos configurados sin perder integridad en reinicios posteriores.
     *
     * @param roleName nombre del rol (prefijo {@code ROLE_})
     * @param description descripción funcional del rol
     * @param assignedPermissions conjunto de permisos PBAC vinculados al rol
     * @return entidad {@link Role} persistida y sincronizada
     */
    private Role upsertRoleWithPermissions(String roleName, String description, Collection<Permission> assignedPermissions) {
        // Paso 1: Recuperar rol existente o instanciar uno nuevo con su descripción inicial.
        Role role = roleRepository.findByName(roleName)
                .orElseGet(() -> Role.builder()
                        .name(roleName)
                        .description(description)
                        .build());

        // Paso 2: Completar descripción si el registro previo carecía de texto descriptivo.
        if (role.getDescription() == null || role.getDescription().isBlank()) {
            role.setDescription(description);
        }
        // Paso 3: Agregar cada permiso faltante al conjunto administrado y guardar cambios.
        assignedPermissions.forEach(role::addPermission);
        return roleRepository.save(role);
    }

    /**
     * Crea los usuarios predeterminados {@code admin} y {@code barista} únicamente cuando no
     * existen previamente, codificando sus contraseñas mediante {@link PasswordEncoder}.
     *
     * @param adminRole entidad {@link Role} de administrador
     * @param baristaRole entidad {@link Role} de barista
     */
    private void seedDefaultUsers(Role adminRole, Role baristaRole) {
        // Paso 1: Sembrar usuario administrador tomando credenciales configurables desde entorno.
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

        // Paso 2: Sembrar usuario operativo barista por defecto si aún no ha sido creado.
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

    /**
     * Tupla interna inmutable que describe cada permiso semilla del sistema.
     *
     * @param name clave única del permiso (ej. {@code ORDER_CREATE})
     * @param description descripción funcional legible
     * @param module agrupación de dominio a la que pertenece el permiso
     */
    private record PermissionDefinition(String name, String description, String module) {
    }
}
