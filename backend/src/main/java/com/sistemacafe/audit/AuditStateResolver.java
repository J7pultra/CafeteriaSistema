package com.sistemacafe.audit;

import com.sistemacafe.domain.model.Customer;
import com.sistemacafe.domain.model.Order;
import com.sistemacafe.domain.model.Product;
import com.sistemacafe.domain.model.Role;
import com.sistemacafe.domain.model.User;
import com.sistemacafe.domain.repository.CustomerRepository;
import com.sistemacafe.domain.repository.OrderRepository;
import com.sistemacafe.domain.repository.ProductRepository;
import com.sistemacafe.domain.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.lang.reflect.Method;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Resuelve snapshots livianos sin proxies perezosos ni credenciales para comparar estados en auditoría.
 */
@Component
@RequiredArgsConstructor
public class AuditStateResolver {

    private final ProductRepository productRepository;
    private final OrderRepository orderRepository;
    private final CustomerRepository customerRepository;
    private final UserRepository userRepository;

    public Long extractEntityIdFromArgs(Object[] args) {
        if (args != null && args.length > 0 && args[0] instanceof Long id) {
            return id;
        }
        return null;
    }

    public String extractEntityIdFromResult(Object result) {
        if (result == null) {
            return null;
        }
        try {
            Method getId = result.getClass().getMethod("getId");
            Object idValue = getId.invoke(result);
            return idValue != null ? String.valueOf(idValue) : null;
        } catch (Exception ex) {
            return null;
        }
    }

    public Map<String, Object> captureSnapshot(String entityName, Long id) {
        if (id == null || entityName == null) {
            return null;
        }
        return switch (entityName) {
            case "Product" -> productRepository.findById(id).map(this::productSnapshot).orElse(null);
            case "Order" -> orderRepository.findById(id).map(this::orderSnapshot).orElse(null);
            case "Customer" -> customerRepository.findById(id).map(this::customerSnapshot).orElse(null);
            case "User" -> userRepository.findById(id).map(this::userSnapshot).orElse(null);
            default -> null;
        };
    }

    private Map<String, Object> productSnapshot(Product product) {
        Map<String, Object> snapshot = new LinkedHashMap<>();
        snapshot.put("id", product.getId());
        snapshot.put("sku", product.getSku());
        snapshot.put("name", product.getName());
        snapshot.put("unitPrice", product.getUnitPrice());
        snapshot.put("stockQuantity", product.getStockQuantity());
        snapshot.put("category", product.getCategory() != null ? product.getCategory().name() : null);
        snapshot.put("active", product.isActive());
        return snapshot;
    }

    private Map<String, Object> orderSnapshot(Order order) {
        Map<String, Object> snapshot = new LinkedHashMap<>();
        snapshot.put("id", order.getId());
        snapshot.put("orderNumber", order.getOrderNumber());
        snapshot.put("status", order.getStatus() != null ? order.getStatus().name() : null);
        snapshot.put("paymentMethod", order.getPaymentMethod() != null ? order.getPaymentMethod().name() : null);
        snapshot.put("totalAmount", order.getTotalAmount());
        return snapshot;
    }

    private Map<String, Object> customerSnapshot(Customer customer) {
        Map<String, Object> snapshot = new LinkedHashMap<>();
        snapshot.put("id", customer.getId());
        snapshot.put("email", customer.getEmail());
        snapshot.put("firstName", customer.getFirstName());
        snapshot.put("lastName", customer.getLastName());
        snapshot.put("tier", customer.getTier() != null ? customer.getTier().name() : null);
        snapshot.put("loyaltyPoints", customer.getLoyaltyPoints());
        snapshot.put("active", customer.isActive());
        return snapshot;
    }

    private Map<String, Object> userSnapshot(User user) {
        Map<String, Object> snapshot = new LinkedHashMap<>();
        snapshot.put("id", user.getId());
        snapshot.put("username", user.getUsername());
        snapshot.put("email", user.getEmail());
        snapshot.put("enabled", user.isEnabled());
        snapshot.put("roles", user.getRoles().stream().map(Role::getName).sorted().collect(Collectors.toList()));
        return snapshot;
    }
}
