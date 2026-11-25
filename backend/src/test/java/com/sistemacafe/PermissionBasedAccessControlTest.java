package com.sistemacafe;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sistemacafe.domain.enums.ProductCategory;
import com.sistemacafe.domain.enums.RoleType;
import com.sistemacafe.domain.model.Permission;
import com.sistemacafe.domain.model.Role;
import com.sistemacafe.domain.model.User;
import com.sistemacafe.domain.repository.PermissionRepository;
import com.sistemacafe.domain.repository.RoleRepository;
import com.sistemacafe.domain.repository.UserRepository;
import com.sistemacafe.dto.ProductRequestDto;
import com.sistemacafe.security.CustomUserDetailsService;
import com.sistemacafe.security.JwtService;
import com.sistemacafe.security.PermissionConstants;
import com.sistemacafe.security.UserPrincipal;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class PermissionBasedAccessControlTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private PermissionRepository permissionRepository;

    @Autowired
    private RoleRepository roleRepository;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private CustomUserDetailsService userDetailsService;

    @Autowired
    private JwtService jwtService;

    @Test
    @DisplayName("DataInitializer debe sembrar permisos base y asignarlos correctamente a ADMIN, BARISTA y CUSTOMER")
    void shouldSeedDefaultPermissionsPerRoleIdempotently() {
        Role adminRole = roleRepository.findByName(RoleType.ROLE_ADMIN).orElseThrow();
        Role baristaRole = roleRepository.findByName(RoleType.ROLE_BARISTA).orElseThrow();
        Role customerRole = roleRepository.findByName(RoleType.ROLE_CUSTOMER).orElseThrow();

        assertThat(adminRole.getPermissions())
                .extracting(Permission::getName)
                .contains(
                        PermissionConstants.PRODUCT_CREATE,
                        PermissionConstants.DASHBOARD_VIEW,
                        PermissionConstants.AUDIT_READ,
                        PermissionConstants.STAFF_BARISTA_MANAGE
                );

        assertThat(baristaRole.getPermissions())
                .extracting(Permission::getName)
                .contains(PermissionConstants.STOCK_ADJUST, PermissionConstants.ORDER_STATUS_UPDATE)
                .doesNotContain(PermissionConstants.DASHBOARD_VIEW, PermissionConstants.PRODUCT_DELETE);

        assertThat(customerRole.getPermissions())
                .extracting(Permission::getName)
                .contains(PermissionConstants.ORDER_CREATE, PermissionConstants.CUSTOMER_READ)
                .doesNotContain(PermissionConstants.CUSTOMER_LIST, PermissionConstants.ORDER_LIST);
    }

    @Test
    @DisplayName("Rol dinámico creado en BD (#41) con permisos granulares debe autorizar endpoints sin código quemado")
    void shouldAuthorizeDynamicDatabaseRoleStrictlyByPermissions() throws Exception {
        Permission dashboardPerm = permissionRepository.findByName(PermissionConstants.DASHBOARD_VIEW).orElseThrow();
        Permission stockPerm = permissionRepository.findByName(PermissionConstants.STOCK_ADJUST).orElseThrow();

        Role supervisorRole = roleRepository.findByName("ROLE_SUPERVISOR_SUCURSAL")
                .orElseGet(() -> roleRepository.save(Role.builder()
                        .name("ROLE_SUPERVISOR_SUCURSAL")
                        .description("Rol dinámico #41 de sucursal")
                        .permissions(Set.of(dashboardPerm, stockPerm))
                        .build()));

        if (!userRepository.existsByUsername("supervisor_norte")) {
            userRepository.save(User.builder()
                    .username("supervisor_norte")
                    .email("supervisor.norte@sistemacafe.com")
                    .password(passwordEncoder.encode("SuperNorte123!"))
                    .enabled(true)
                    .roles(Set.of(supervisorRole))
                    .build());
        }

        UserPrincipal principal = (UserPrincipal) userDetailsService.loadUserByUsername("supervisor_norte");
        assertThat(principal.getAuthorities())
                .extracting(GrantedAuthority::getAuthority)
                .contains("ROLE_SUPERVISOR_SUCURSAL", PermissionConstants.DASHBOARD_VIEW, PermissionConstants.STOCK_ADJUST)
                .doesNotContain(PermissionConstants.PRODUCT_CREATE);

        String jwt = jwtService.generateToken(principal);

        mockMvc.perform(get("/api/v1/dashboard/metrics")
                        .header("Authorization", "Bearer " + jwt))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true));

        mockMvc.perform(get("/api/v1/products/low-stock")
                        .header("Authorization", "Bearer " + jwt))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true));

        ProductRequestDto productRequest = ProductRequestDto.builder()
                .sku("PBAC-DENY-01")
                .name("Producto No Autorizado")
                .unitPrice(new BigDecimal("4.50"))
                .stockQuantity(10)
                .category(ProductCategory.BEBIDAS_CALIENTES)
                .build();

        mockMvc.perform(post("/api/v1/products")
                        .header("Authorization", "Bearer " + jwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(productRequest)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("ACCESS_DENIED"));

        mockMvc.perform(get("/api/v1/users/baristas")
                        .header("Authorization", "Bearer " + jwt))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("ACCESS_DENIED"));
    }
}
