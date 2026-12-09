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
 * Resuelve snapshots livianos y deterministas de entidades de dominio para comparar
 * estado previo y posterior en los registros de auditoría.
 *
 * <p>Construye mapas explícitos ({@link LinkedHashMap}) en lugar de serializar entidades JPA
 * directamente, evitando así errores {@code LazyInitializationException} por proxies de Hibernate,
 * ciclos bidireccionales y exposición de credenciales (como hashes de contraseña de {@link User}).
 */
@Component
@RequiredArgsConstructor
public class AuditStateResolver {

    private final ProductRepository productRepository;
    private final OrderRepository orderRepository;
    private final CustomerRepository customerRepository;
    private final UserRepository userRepository;

    /**
     * Extrae el identificador de la entidad desde el primer argumento del método interceptado
     * cuando este sigue la convención de recibir un {@link Long} como clave primaria.
     *
     * @param args arreglo de argumentos capturados por el punto de unión AOP
     * @return identificador {@link Long} si el primer argumento es numérico, o {@code null} en caso contrario
     */
    public Long extractEntityIdFromArgs(Object[] args) {
        if (args != null && args.length > 0 && args[0] instanceof Long id) {
            return id;
        }
        return null;
    }

    /**
     * Obtiene el identificador de la entidad a partir del objeto retornado por un método de servicio
     * invocando reflexivamente su método {@code getId()}.
     *
     * @param result objeto devuelto por el método auditado (usualmente un DTO de respuesta)
     * @return identificador convertido a cadena o {@code null} si el retorno es nulo o no expone {@code getId()}
     */
    public String extractEntityIdFromResult(Object result) {
        if (result == null) {
            return null;
        }
        try {
            // Paso 1: Resolver por reflexión el descriptor getId() presente en los DTO de respuesta del sistema.
            Method getId = result.getClass().getMethod("getId");
            // Paso 2: Invocar getId() y transformar el valor devuelto en texto para almacenarlo en audit_logs.
            Object idValue = getId.invoke(result);
            return idValue != null ? String.valueOf(idValue) : null;
        } catch (Exception ex) {
            return null;
        }
    }

    /**
     * Consulta la base de datos por entidad e identificador y genera una proyección controlada
     * con los atributos relevantes para auditoría.
     *
     * @param entityName nombre lógico de la entidad declarada en {@link Audited}
     * @param id clave primaria del registro en base de datos
     * @return mapa ordenado con el snapshot de la entidad, o {@code null} si no existe o la entidad no está mapeada
     */
    public Map<String, Object> captureSnapshot(String entityName, Long id) {
        if (id == null || entityName == null) {
            return null;
        }
        // Despachar hacia el repositorio y proyector específicos según el nombre lógico de la entidad.
        return switch (entityName) {
            case "Product" -> productRepository.findById(id).map(this::productSnapshot).orElse(null);
            case "Order" -> orderRepository.findById(id).map(this::orderSnapshot).orElse(null);
            case "Customer" -> customerRepository.findById(id).map(this::customerSnapshot).orElse(null);
            case "User" -> userRepository.findById(id).map(this::userSnapshot).orElse(null);
            default -> null;
        };
    }

    /**
     * Construye el snapshot seguro de un producto sin relaciones perezosas.
     *
     * @param product entidad {@link Product} persistida
     * @return mapa ordenado con SKU, nombre, precio, stock, categoría y estado activo
     */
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

    /**
     * Construye el snapshot seguro de un pedido enfocado en estado, pago y monto total.
     *
     * @param order entidad {@link Order} persistida
     * @return mapa ordenado con identificador, número de orden, estado, método de pago y total
     */
    private Map<String, Object> orderSnapshot(Order order) {
        Map<String, Object> snapshot = new LinkedHashMap<>();
        snapshot.put("id", order.getId());
        snapshot.put("orderNumber", order.getOrderNumber());
        snapshot.put("status", order.getStatus() != null ? order.getStatus().name() : null);
        snapshot.put("paymentMethod", order.getPaymentMethod() != null ? order.getPaymentMethod().name() : null);
        snapshot.put("totalAmount", order.getTotalAmount());
        return snapshot;
    }

    /**
     * Construye el snapshot seguro de un cliente incluyendo nivel de lealtad y puntos acumulados.
     *
     * @param customer entidad {@link Customer} persistida
     * @return mapa ordenado con datos principales de perfil, tier, puntos y vigencia
     */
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

    /**
     * Construye el snapshot seguro de una cuenta de usuario omitiendo explícitamente el hash de contraseña.
     *
     * @param user entidad {@link User} persistida
     * @return mapa ordenado con identificador, username, correo, estado habilitado y nombres de roles ordenados
     */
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
