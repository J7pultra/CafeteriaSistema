package com.sistemacafe.service.impl;

import com.sistemacafe.audit.Audited;
import com.sistemacafe.domain.enums.AuditActionType;
import com.sistemacafe.domain.model.Customer;
import com.sistemacafe.domain.repository.CustomerRepository;
import com.sistemacafe.dto.CustomerRequestDto;
import com.sistemacafe.dto.CustomerResponseDto;
import com.sistemacafe.exception.DuplicateResourceException;
import com.sistemacafe.exception.ResourceNotFoundException;
import com.sistemacafe.mapper.CustomerMapper;
import com.sistemacafe.service.CustomerService;
import lombok.RequiredArgsConstructor;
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

    @Override
    @Transactional(readOnly = true)
    public CustomerResponseDto getCustomerById(Long id) {
        return customerMapper.toResponseDto(findCustomerOrThrow(id));
    }

    @Override
    @Transactional(readOnly = true)
    public CustomerResponseDto getCustomerByEmail(String email) {
        return customerRepository.findByEmail(normalizeEmail(email))
                .map(customerMapper::toResponseDto)
                .orElseThrow(() -> new ResourceNotFoundException("Cliente", "email", email));
    }

    @Override
    @Transactional(readOnly = true)
    public Page<CustomerResponseDto> getAllCustomers(Pageable pageable) {
        return customerRepository.findByActiveTrue(pageable)
                .map(customerMapper::toResponseDto);
    }

    @Override
    @Transactional(readOnly = true)
    public Page<CustomerResponseDto> searchCustomers(String keyword, Pageable pageable) {
        return customerRepository.searchCustomers(keyword, pageable)
                .map(customerMapper::toResponseDto);
    }

    @Override
    @Transactional
    @Audited(action = AuditActionType.DELETE, entity = "Customer")
    @CacheEvict(value = "dashboard_metrics", allEntries = true)
    public void deactivateCustomer(Long id) {
        Customer customer = findCustomerOrThrow(id);
        customer.setActive(false);
        customerRepository.save(customer);
    }

    @Override
    @Transactional
    @CacheEvict(value = "dashboard_metrics", allEntries = true)
    public CustomerResponseDto addLoyaltyPoints(Long id, int points) {
        Customer customer = findCustomerOrThrow(id);
        customer.addLoyaltyPoints(points);
        Customer saved = customerRepository.save(customer);
        return customerMapper.toResponseDto(saved);
    }

    private Customer findCustomerOrThrow(Long id) {
        return customerRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Cliente", "id", id));
    }

    private String normalizeEmail(String email) {
        return email.toLowerCase().trim();
    }

    private void validateEmailUniquenessOnUpdate(Customer customer, String rawEmail) {
        String normalizedEmail = normalizeEmail(rawEmail);
        if (!customer.getEmail().equalsIgnoreCase(normalizedEmail) && customerRepository.existsByEmail(normalizedEmail)) {
            throw new DuplicateResourceException("El correo " + normalizedEmail + " ya está en uso por otro cliente.");
        }
    }
}
