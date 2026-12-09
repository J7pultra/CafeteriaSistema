package com.sistemacafe.service.impl;

import com.sistemacafe.audit.Audited;
import com.sistemacafe.domain.enums.AuditActionType;
import com.sistemacafe.domain.enums.CustomerTier;
import com.sistemacafe.domain.model.Customer;
import com.sistemacafe.domain.repository.CustomerRepository;
import com.sistemacafe.domain.repository.UserRepository;
import com.sistemacafe.dto.CustomerRequestDto;
import com.sistemacafe.dto.CustomerResponseDto;
import com.sistemacafe.exception.DuplicateResourceException;
import com.sistemacafe.exception.ResourceNotFoundException;
import com.sistemacafe.exception.UnauthorizedOperationException;
import com.sistemacafe.mapper.CustomerMapper;
import com.sistemacafe.security.AuthenticatedAccessHelper;
import com.sistemacafe.security.PermissionConstants;
import com.sistemacafe.service.CustomerService;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Implementación de {@link CustomerService} para CRUD de clientes y gestión de puntos de lealtad.
 */
@Service
@RequiredArgsConstructor
public class CustomerServiceImpl implements CustomerService {

    private final CustomerRepository customerRepository;
    private final CustomerMapper customerMapper;
    private UserRepository userRepository;

    /** Inyección opcional usada por {@link AuthenticatedAccessHelper} para resolver el correo del llamante. */
    @Autowired(required = false)
    public void setUserRepository(UserRepository userRepository) {
        this.userRepository = userRepository;
    }

    /** Registra un nuevo cliente verificando unicidad de correo y limpiando caché del dashboard. */
    @Override
    @Transactional
    @Audited(action = AuditActionType.CREATE, entity = "Customer")
    @CacheEvict(value = "dashboard_metrics", allEntries = true)
    public CustomerResponseDto createCustomer(CustomerRequestDto requestDto) {
        String normalizedEmail = normalizeEmail(requestDto.getEmail());
        if (customerRepository.existsByEmail(normalizedEmail)) {
            throw new DuplicateResourceException("Ya existe un cliente registrado con el correo: " + normalizedEmail);
        }

        Customer customer = customerMapper.toEntity(requestDto);
        Customer saved = customerRepository.save(customer);
        return customerMapper.toResponseDto(saved);
    }

    /** Actualiza los datos de contacto de un cliente garantizando que su correo no duplique otro registro. */
    @Override
    @Transactional
    @Audited(action = AuditActionType.UPDATE, entity = "Customer")
    @CacheEvict(value = "dashboard_metrics", allEntries = true)
    public CustomerResponseDto updateCustomer(Long id, CustomerRequestDto requestDto) {
        Customer customer = findCustomerOrThrow(id);
        validateEmailUniquenessOnUpdate(customer, requestDto.getEmail());

        customerMapper.updateEntityFromDto(customer, requestDto);
        Customer updated = customerRepository.save(customer);
        return customerMapper.toResponseDto(updated);
    }

    /**
     * Obtiene o aprovisiona automáticamente la ficha de fidelidad del usuario autenticado actual.
     * Si el usuario registrado aún no tiene ficha {@link Customer}, la crea con nivel {@code BRONZE}.
     */
    @Override
    @Transactional
    public CustomerResponseDto getCurrentCustomerProfile() {
        // Paso 1: Resolver identidad autenticada y exigir correo asociado
        AuthenticatedAccessHelper.CallerIdentity caller = AuthenticatedAccessHelper
                .resolveCaller(userRepository, PermissionConstants.CUSTOMER_LIST)
                .orElseThrow(() -> new UnauthorizedOperationException("Se requiere una sesión autenticada válida."));

        String email = caller.email();
        if (email == null || email.isBlank()) {
            throw new UnauthorizedOperationException("La cuenta autenticada no posee un correo electrónico asociado.");
        }

        // Paso 2: Recuperar cliente existente o crear perfil inicial BRONZE de manera transparente
        String normalizedEmail = normalizeEmail(email);
        Customer customer = customerRepository.findByEmail(normalizedEmail)
                .orElseGet(() -> customerRepository.save(Customer.builder()
                        .firstName(caller.username() != null ? caller.username() : "Cliente")
                        .lastName("Sistema Café")
                        .email(normalizedEmail)
                        .loyaltyPoints(0)
                        .tier(CustomerTier.BRONZE)
                        .active(true)
                        .build()));

        return customerMapper.toResponseDto(customer);
    }

    /** Consulta un cliente por ID aplicando control Anti-IDOR (solo el titular o personal con {@code CUSTOMER_LIST}). */
    @Override
    @Transactional(readOnly = true)
    public CustomerResponseDto getCustomerById(Long id) {
        Customer customer = findCustomerOrThrow(id);
        AuthenticatedAccessHelper.verifyOwnershipOrStaff(
                customer.getEmail(),
                PermissionConstants.CUSTOMER_LIST,
                userRepository,
                "No posee permisos para consultar la ficha de otro cliente."
        );
        return customerMapper.toResponseDto(customer);
    }

    /** Consulta un cliente por correo aplicando verificación Anti-IDOR de titularidad o rol staff. */
    @Override
    @Transactional(readOnly = true)
    public CustomerResponseDto getCustomerByEmail(String email) {
        String normalizedEmail = normalizeEmail(email);
        AuthenticatedAccessHelper.verifyOwnershipOrStaff(
                normalizedEmail,
                PermissionConstants.CUSTOMER_LIST,
                userRepository,
                "No posee permisos para consultar la ficha de otro cliente."
        );
        return customerRepository.findByEmail(normalizedEmail)
                .map(customerMapper::toResponseDto)
                .orElseThrow(() -> new ResourceNotFoundException("Cliente", "email", email));
    }

    /** Lista paginada de clientes activos. */
    @Override
    @Transactional(readOnly = true)
    public Page<CustomerResponseDto> getAllCustomers(Pageable pageable) {
        return customerRepository.findByActiveTrue(pageable)
                .map(customerMapper::toResponseDto);
    }

    /** Busca clientes activos por nombre, apellido o correo electrónico. */
    @Override
    @Transactional(readOnly = true)
    public Page<CustomerResponseDto> searchCustomers(String keyword, Pageable pageable) {
        return customerRepository.searchCustomers(keyword, pageable)
                .map(customerMapper::toResponseDto);
    }

    /** Desactiva lógicamente a un cliente (`active = false`) con registro en auditoría. */
    @Override
    @Transactional
    @Audited(action = AuditActionType.DELETE, entity = "Customer")
    @CacheEvict(value = "dashboard_metrics", allEntries = true)
    public void deactivateCustomer(Long id) {
        Customer customer = findCustomerOrThrow(id);
        customer.setActive(false);
        customerRepository.save(customer);
    }

    /** Suma puntos de lealtad al cliente, recalcula su nivel (Bronze/Silver/Gold/Platinum) e invalida métricas. */
    @Override
    @Transactional
    @CacheEvict(value = "dashboard_metrics", allEntries = true)
    public CustomerResponseDto addLoyaltyPoints(Long id, int points) {
        Customer customer = findCustomerOrThrow(id);
        customer.addLoyaltyPoints(points);
        Customer saved = customerRepository.save(customer);
        return customerMapper.toResponseDto(saved);
    }

    /** Recupera un cliente por ID o lanza {@link ResourceNotFoundException}. */
    private Customer findCustomerOrThrow(Long id) {
        return customerRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Cliente", "id", id));
    }

    /** Normaliza el correo electrónico en minúsculas y sin espacios extremos. */
    private String normalizeEmail(String email) {
        return email.toLowerCase().trim();
    }

    /** Valida que el nuevo correo no pertenezca ya a otro cliente distinto. */
    private void validateEmailUniquenessOnUpdate(Customer customer, String rawEmail) {
        String normalizedEmail = normalizeEmail(rawEmail);
        if (!customer.getEmail().equalsIgnoreCase(normalizedEmail) && customerRepository.existsByEmail(normalizedEmail)) {
            throw new DuplicateResourceException("El correo " + normalizedEmail + " ya está en uso por otro cliente.");
        }
    }
}
