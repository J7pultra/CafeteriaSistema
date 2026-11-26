package com.sistemacafe.service.impl;

import com.sistemacafe.audit.Audited;
import com.sistemacafe.domain.enums.AuditActionType;
import com.sistemacafe.domain.enums.CustomerTier;
import com.sistemacafe.domain.enums.OrderStatus;
import com.sistemacafe.domain.model.Customer;
import com.sistemacafe.domain.model.Order;
import com.sistemacafe.domain.model.OrderItem;
import com.sistemacafe.domain.model.Product;
import com.sistemacafe.domain.repository.CustomerRepository;
import com.sistemacafe.domain.repository.OrderRepository;
import com.sistemacafe.domain.repository.ProductRepository;
import com.sistemacafe.domain.repository.UserRepository;
import com.sistemacafe.dto.GuestCheckoutRequestDto;
import com.sistemacafe.dto.OrderCreateRequestDto;
import com.sistemacafe.dto.OrderItemRequestDto;
import com.sistemacafe.dto.OrderResponseDto;
import com.sistemacafe.exception.BusinessRuleException;
import com.sistemacafe.exception.InsufficientStockException;
import com.sistemacafe.exception.InvalidOrderTransitionException;
import com.sistemacafe.exception.ResourceNotFoundException;
import com.sistemacafe.exception.UnauthorizedOperationException;
import com.sistemacafe.mapper.OrderMapper;
import com.sistemacafe.security.AuthenticatedAccessHelper;
import com.sistemacafe.security.PermissionConstants;
import com.sistemacafe.service.OrderService;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Caching;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

/**
 * Implementación de {@link OrderService} con validación de stock, cálculo fiscal y máquina de estados.
 */
@Service
@RequiredArgsConstructor
public class OrderServiceImpl implements OrderService {

    private static final BigDecimal DEFAULT_TAX_RATE = BigDecimal.valueOf(0.12);
    private static final String ORDER_PREFIX = "ORD-";

    private final OrderRepository orderRepository;
    private final CustomerRepository customerRepository;
    private final ProductRepository productRepository;
    private final OrderMapper orderMapper;
    private UserRepository userRepository;

    @Autowired(required = false)
    public void setUserRepository(UserRepository userRepository) {
        this.userRepository = userRepository;
    }

    @Override
    @Transactional
    @Audited(action = AuditActionType.CREATE, entity = "Order")
    @Caching(evict = {
            @CacheEvict(value = "products", allEntries = true),
            @CacheEvict(value = "product_detail", allEntries = true),
            @CacheEvict(value = "low_stock_products", allEntries = true),
            @CacheEvict(value = "dashboard_metrics", allEntries = true)
    })
    public OrderResponseDto createOrder(OrderCreateRequestDto requestDto) {
        return executeOrderCreation(requestDto);
    }

    @Override
    @Transactional
    @Audited(action = AuditActionType.CREATE, entity = "Order")
    @Caching(evict = {
            @CacheEvict(value = "products", allEntries = true),
            @CacheEvict(value = "product_detail", allEntries = true),
            @CacheEvict(value = "low_stock_products", allEntries = true),
            @CacheEvict(value = "dashboard_metrics", allEntries = true)
    })
    public OrderResponseDto processGuestCheckout(GuestCheckoutRequestDto dto) {
        Customer customer = resolveOrCreateGuestCustomer(dto);
        OrderCreateRequestDto orderDto = OrderCreateRequestDto.builder()
                .customerId(customer.getId())
                .paymentMethod(dto.getPaymentMethod())
                .notes(dto.getNotes())
                .items(dto.getItems())
                .build();

        return executeOrderCreation(orderDto);
    }

    @Override
    @Transactional(readOnly = true)
    public OrderResponseDto getOrderById(Long id) {
        Order order = findOrderOrThrow(id);
        verifyOrderReadAccess(order.getCustomer());
        return orderMapper.toResponseDto(order);
    }

    @Override
    @Transactional(readOnly = true)
    public OrderResponseDto getOrderByOrderNumber(String orderNumber) {
        Order order = orderRepository.findByOrderNumber(orderNumber)
                .orElseThrow(() -> new ResourceNotFoundException("Orden", "orderNumber", orderNumber));
        verifyOrderReadAccess(order.getCustomer());
        return orderMapper.toResponseDto(order);
    }

    @Override
    @Transactional(readOnly = true)
    public Page<OrderResponseDto> getAllOrders(OrderStatus status, Pageable pageable) {
        Page<Order> page = status != null
                ? orderRepository.findByStatus(status, pageable)
                : orderRepository.findAll(pageable);
        return page.map(orderMapper::toResponseDto);
    }

    @Override
    @Transactional(readOnly = true)
    public Page<OrderResponseDto> getCurrentCustomerOrders(Pageable pageable) {
        AuthenticatedAccessHelper.CallerIdentity caller = AuthenticatedAccessHelper
                .resolveCaller(userRepository, PermissionConstants.ORDER_LIST)
                .orElseThrow(() -> new UnauthorizedOperationException("Se requiere una sesión autenticada válida."));

        if (caller.email() == null || caller.email().isBlank()) {
            return Page.empty(pageable);
        }

        return customerRepository.findByEmail(caller.email().toLowerCase().trim())
                .map(c -> orderRepository.findByCustomerId(c.getId(), pageable).map(orderMapper::toResponseDto))
                .orElseGet(() -> Page.empty(pageable));
    }

    @Override
    @Transactional(readOnly = true)
    public Page<OrderResponseDto> getOrdersByCustomer(Long customerId, Pageable pageable) {
        Customer customer = customerRepository.findById(customerId)
                .orElseThrow(() -> new ResourceNotFoundException("Cliente", "id", customerId));
        verifyOrderReadAccess(customer);
        return orderRepository.findByCustomerId(customerId, pageable).map(orderMapper::toResponseDto);
    }

    private void verifyOrderReadAccess(Customer customer) {
        String ownerEmail = customer != null ? customer.getEmail() : null;
        AuthenticatedAccessHelper.verifyOwnershipOrStaff(
                ownerEmail,
                PermissionConstants.ORDER_LIST,
                userRepository,
                "No posee permisos para consultar pedidos de otro cliente."
        );
    }

    @Override
    @Transactional
    @Audited(action = AuditActionType.STATUS_CHANGE, entity = "Order")
    @Caching(evict = {
            @CacheEvict(value = "products", allEntries = true),
            @CacheEvict(value = "product_detail", allEntries = true),
            @CacheEvict(value = "low_stock_products", allEntries = true),
            @CacheEvict(value = "dashboard_metrics", allEntries = true)
    })
    public OrderResponseDto updateOrderStatus(Long id, OrderStatus newStatus) {
        Order order = findOrderOrThrow(id);
        OrderStatus current = order.getStatus();
        OrderStatus normCurrent = normalizeStatus(current);
        OrderStatus normNew = normalizeStatus(newStatus);

        validateMutableOrderStatus(normCurrent, normNew);

        if (normNew == OrderStatus.CANCELADO) {
            return cancelOrderInternal(order);
        }

        if (!isValidStatusTransition(normCurrent, normNew)) {
            throw new InvalidOrderTransitionException(String.format(
                    "Transición de estado no permitida: de %s a %s. El flujo válido es: "
                            + "PENDIENTE -> CONFIRMADO -> EN_PREPARACION -> LISTO -> ENTREGADO",
                    current, newStatus));
        }

        order.setStatus(newStatus);
        Order updated = orderRepository.save(order);
        return orderMapper.toResponseDto(updated);
    }

    @Override
    @Transactional
    @Audited(action = AuditActionType.STATUS_CHANGE, entity = "Order")
    @Caching(evict = {
            @CacheEvict(value = "products", allEntries = true),
            @CacheEvict(value = "product_detail", allEntries = true),
            @CacheEvict(value = "low_stock_products", allEntries = true),
            @CacheEvict(value = "dashboard_metrics", allEntries = true)
    })
    public OrderResponseDto cancelOrder(Long id) {
        return cancelOrderInternal(findOrderOrThrow(id));
    }

    private OrderResponseDto executeOrderCreation(OrderCreateRequestDto requestDto) {
        Customer customer = findActiveCustomerOrThrow(requestDto.getCustomerId());
        validateOrderItemsPresent(requestDto.getItems());

        Order order = buildNewOrder(customer, requestDto);
        for (OrderItemRequestDto itemDto : requestDto.getItems()) {
            appendOrderItemAndDeductStock(order, itemDto);
        }

        order.recalculateTotals(DEFAULT_TAX_RATE);
        awardLoyaltyPoints(customer, order.getTotalAmount());

        Order savedOrder = orderRepository.save(order);
        return orderMapper.toResponseDto(savedOrder);
    }

    private Customer findActiveCustomerOrThrow(Long customerId) {
        Customer customer = customerRepository.findById(customerId)
                .orElseThrow(() -> new ResourceNotFoundException("Cliente", "id", customerId));
        if (!customer.isActive()) {
            throw new BusinessRuleException("No se pueden procesar órdenes para un cliente inactivo.");
        }
        return customer;
    }

    private void validateOrderItemsPresent(List<OrderItemRequestDto> items) {
        if (items == null || items.isEmpty()) {
            throw new BusinessRuleException("La orden debe contener al menos un producto.");
        }
    }

    private Order buildNewOrder(Customer customer, OrderCreateRequestDto requestDto) {
        String orderNumber = ORDER_PREFIX + UUID.randomUUID().toString().substring(0, 8).toUpperCase();
        return Order.builder()
                .orderNumber(orderNumber)
                .customer(customer)
                .status(OrderStatus.CONFIRMADO)
                .paymentMethod(requestDto.getPaymentMethod())
                .notes(requestDto.getNotes() != null ? requestDto.getNotes().trim() : null)
                .build();
    }

    private void appendOrderItemAndDeductStock(Order order, OrderItemRequestDto itemDto) {
        Product product = productRepository.findById(itemDto.getProductId())
                .orElseThrow(() -> new ResourceNotFoundException("Producto", "id", itemDto.getProductId()));

        if (!product.isActive()) {
            throw new BusinessRuleException("El producto " + product.getName() + " está inactivo en catálogo.");
        }
        if (product.getStockQuantity() < itemDto.getQuantity()) {
            throw new InsufficientStockException(
                    product.getName(), product.getStockQuantity(), itemDto.getQuantity());
        }

        product.reduceStock(itemDto.getQuantity());
        productRepository.save(product);

        OrderItem orderItem = OrderItem.builder()
                .product(product)
                .quantity(itemDto.getQuantity())
                .unitPrice(product.getUnitPrice())
                .build();
        orderItem.calculateSubtotal();
        order.addItem(orderItem);
    }

    private void awardLoyaltyPoints(Customer customer, BigDecimal totalAmount) {
        int earnedPoints = totalAmount.intValue();
        if (earnedPoints > 0) {
            customer.addLoyaltyPoints(earnedPoints);
            customerRepository.save(customer);
        }
    }

    private Customer resolveOrCreateGuestCustomer(GuestCheckoutRequestDto dto) {
        String email = dto.getEmail().toLowerCase().trim();
        return customerRepository.findByEmail(email).orElseGet(() -> {
            String[] parts = dto.getFullName().trim().split("\\s+", 2);
            String firstName = parts[0];
            String lastName = parts.length > 1 ? parts[1] : "Cliente";
            return customerRepository.save(Customer.builder()
                    .firstName(firstName)
                    .lastName(lastName)
                    .email(email)
                    .phone(dto.getPhone() != null ? dto.getPhone().trim() : null)
                    .tier(CustomerTier.BRONZE)
                    .loyaltyPoints(0)
                    .active(true)
                    .build());
        });
    }

    private Order findOrderOrThrow(Long id) {
        return orderRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Orden", "id", id));
    }

    private void validateMutableOrderStatus(OrderStatus normCurrent, OrderStatus normNew) {
        if (normCurrent == OrderStatus.CANCELADO) {
            throw new InvalidOrderTransitionException("No se puede modificar el estado de una orden cancelada.");
        }
        if (normCurrent == OrderStatus.ENTREGADO && normNew != OrderStatus.ENTREGADO) {
            throw new InvalidOrderTransitionException("Una orden ya entregada no puede cambiar de estado.");
        }
    }

    private OrderResponseDto cancelOrderInternal(Order order) {
        OrderStatus current = normalizeStatus(order.getStatus());
        if (current == OrderStatus.CANCELADO) {
            throw new BusinessRuleException("La orden ya se encuentra cancelada.");
        }
        if (current == OrderStatus.ENTREGADO) {
            throw new BusinessRuleException("No se puede cancelar una orden que ya ha sido entregada.");
        }

        restoreOrderStock(order);
        order.setStatus(OrderStatus.CANCELADO);
        Order updated = orderRepository.save(order);
        return orderMapper.toResponseDto(updated);
    }

    private void restoreOrderStock(Order order) {
        for (OrderItem item : order.getItems()) {
            Product product = item.getProduct();
            if (product != null) {
                product.addStock(item.getQuantity());
                productRepository.save(product);
            }
        }
    }

    private boolean isValidStatusTransition(OrderStatus current, OrderStatus next) {
        if (current == next || next == OrderStatus.CANCELADO) {
            return true;
        }
        return switch (current) {
            case PENDIENTE -> next == OrderStatus.CONFIRMADO;
            case CONFIRMADO -> next == OrderStatus.EN_PREPARACION;
            case EN_PREPARACION -> next == OrderStatus.LISTO;
            case LISTO -> next == OrderStatus.ENTREGADO;
            default -> false;
        };
    }

    private OrderStatus normalizeStatus(OrderStatus status) {
        if (status == null) {
            return OrderStatus.PENDIENTE;
        }
        return switch (status) {
            case PENDING, PENDIENTE -> OrderStatus.PENDIENTE;
            case CONFIRMED, CONFIRMADO -> OrderStatus.CONFIRMADO;
            case PREPARING, EN_PREPARACION -> OrderStatus.EN_PREPARACION;
            case READY_FOR_PICKUP, LISTO -> OrderStatus.LISTO;
            case IN_DELIVERY, DELIVERED, ENTREGADO -> OrderStatus.ENTREGADO;
            case CANCELLED, CANCELADO -> OrderStatus.CANCELADO;
        };
    }
}
