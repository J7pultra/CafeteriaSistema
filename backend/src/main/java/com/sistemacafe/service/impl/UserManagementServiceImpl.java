package com.sistemacafe.service.impl;

import com.sistemacafe.audit.Audited;
import com.sistemacafe.domain.enums.AuditActionType;
import com.sistemacafe.domain.enums.RoleType;
import com.sistemacafe.domain.model.Role;
import com.sistemacafe.domain.model.User;
import com.sistemacafe.domain.repository.RoleRepository;
import com.sistemacafe.domain.repository.UserRepository;
import com.sistemacafe.dto.BaristaCreateRequestDto;
import com.sistemacafe.dto.StaffUserResponseDto;
import com.sistemacafe.exception.BusinessRuleException;
import com.sistemacafe.exception.DuplicateResourceException;
import com.sistemacafe.exception.ResourceNotFoundException;
import com.sistemacafe.service.UserManagementService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Implementación de {@link UserManagementService} para administración de personal barista.
 */
@Service
@RequiredArgsConstructor
public class UserManagementServiceImpl implements UserManagementService {

    private final UserRepository userRepository;
    private final RoleRepository roleRepository;
    private final PasswordEncoder passwordEncoder;

    /** Lista todas las cuentas de usuario con rol {@link RoleType#ROLE_BARISTA}. */
    @Override
    @Transactional(readOnly = true)
    public List<StaffUserResponseDto> listBaristas() {
        return userRepository.findByRoleName(RoleType.ROLE_BARISTA).stream()
                .map(this::toStaffDto)
                .collect(Collectors.toList());
    }

    /**
     * Crea una cuenta de personal barista validando unicidad de credenciales y cifrando la clave.
     *
     * @param dto datos de alta del barista (username, email, password).
     * @return ficha del usuario creado sin exponer credenciales.
     */
    @Override
    @Transactional
    @Audited(action = AuditActionType.CREATE, entity = "User")
    public StaffUserResponseDto createBarista(BaristaCreateRequestDto dto) {
        String username = dto.getUsername().trim();
        String email = dto.getEmail().toLowerCase().trim();

        validateUniqueStaffCredentials(username, email);
        Role baristaRole = resolveBaristaRole();

        User user = User.builder()
                .username(username)
                .email(email)
                .password(passwordEncoder.encode(dto.getPassword()))
                .enabled(true)
                .roles(Set.of(baristaRole))
                .build();

        User saved = userRepository.save(user);
        return toStaffDto(saved);
    }

    /** Habilita o suspende la cuenta de un miembro del personal protegiendo cuentas Admin contra bloqueo. */
    @Override
    @Transactional
    @Audited(action = AuditActionType.STATUS_CHANGE, entity = "User")
    public StaffUserResponseDto updateUserStatus(Long id, boolean enabled) {
        User user = findUserOrThrow(id);
        validateStatusTransition(user, enabled);

        user.setEnabled(enabled);
        User updated = userRepository.save(user);
        return toStaffDto(updated);
    }

    /** Verifica que el usuario y correo del nuevo miembro de personal no existan previamente. */
    private void validateUniqueStaffCredentials(String username, String email) {
        if (userRepository.existsByUsername(username)) {
            throw new DuplicateResourceException(
                    "El nombre de usuario '" + username + "' ya se encuentra registrado.");
        }
        if (userRepository.existsByEmail(email)) {
            throw new DuplicateResourceException(
                    "El correo electrónico '" + email + "' ya se encuentra registrado.");
        }
    }

    /** Busca o crea de forma idempotente el rol {@link RoleType#ROLE_BARISTA}. */
    private Role resolveBaristaRole() {
        return roleRepository.findByName(RoleType.ROLE_BARISTA)
                .orElseGet(() -> roleRepository.save(Role.builder()
                        .name(RoleType.ROLE_BARISTA)
                        .description("Barista y operador de pedidos y comandas")
                        .build()));
    }

    /** Recupera un usuario por ID o lanza {@link ResourceNotFoundException}. */
    private User findUserOrThrow(Long id) {
        return userRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Usuario", "id", id));
    }

    /** Impide deshabilitar cuentas con rol {@link RoleType#ROLE_ADMIN} para evitar bloqueos administrativos. */
    private void validateStatusTransition(User user, boolean enabled) {
        boolean isAdmin = user.getRoles().stream()
                .anyMatch(role -> RoleType.ROLE_ADMIN.name().equals(role.getName()));
        if (isAdmin && !enabled) {
            throw new BusinessRuleException("No se puede desactivar una cuenta de Administrador.");
        }
    }

    /** Proyecta la entidad {@link User} hacia el DTO de personal {@link StaffUserResponseDto}. */
    private StaffUserResponseDto toStaffDto(User user) {
        List<String> roleNames = user.getRoles().stream()
                .map(Role::getName)
                .sorted()
                .collect(Collectors.toList());

        return StaffUserResponseDto.builder()
                .id(user.getId())
                .username(user.getUsername())
                .email(user.getEmail())
                .enabled(user.isEnabled())
                .roles(roleNames)
                .createdAt(user.getCreatedAt())
                .updatedAt(user.getUpdatedAt())
                .build();
    }
}
