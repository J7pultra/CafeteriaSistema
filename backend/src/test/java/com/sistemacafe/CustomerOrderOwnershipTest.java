package com.sistemacafe;

import com.sistemacafe.domain.enums.CustomerTier;
import com.sistemacafe.domain.model.Customer;
import com.sistemacafe.domain.model.Order;
import com.sistemacafe.domain.repository.CustomerRepository;
import com.sistemacafe.domain.repository.OrderRepository;
import com.sistemacafe.domain.repository.ProductRepository;
import com.sistemacafe.domain.repository.UserRepository;
import com.sistemacafe.dto.CustomerResponseDto;
import com.sistemacafe.mapper.CustomerMapper;
import com.sistemacafe.mapper.OrderMapper;
import com.sistemacafe.security.UserPrincipal;
import com.sistemacafe.service.impl.CustomerServiceImpl;
import com.sistemacafe.service.impl.OrderServiceImpl;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class CustomerOrderOwnershipTest {

    @Mock
    private CustomerRepository customerRepository;

    @Mock
    private OrderRepository orderRepository;

    @Mock
    private ProductRepository productRepository;

    @Mock
    private UserRepository userRepository;

    @Spy
    private CustomerMapper customerMapper;

    @Spy
    private OrderMapper orderMapper;

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    private void authenticateCustomer(String username, String email) {
        UserPrincipal principal = new UserPrincipal(
                10L,
                username,
                email,
                "encoded",
                true,
                List.of("ROLE_CUSTOMER"),
                List.of("CUSTOMER_READ", "ORDER_READ"),
                List.of(
                        new SimpleGrantedAuthority("ROLE_CUSTOMER"),
                        new SimpleGrantedAuthority("CUSTOMER_READ"),
                        new SimpleGrantedAuthority("ORDER_READ")
                )
        );
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, null, principal.getAuthorities())
        );
    }

    @Test
    void getCurrentCustomerProfile_createsBronzeProfileWhenMissing() {
        authenticateCustomer("Auqui", "auqui@sistemacafe.com");
        CustomerServiceImpl service = new CustomerServiceImpl(customerRepository, customerMapper);
        service.setUserRepository(userRepository);

        when(customerRepository.findByEmail("auqui@sistemacafe.com")).thenReturn(Optional.empty());
        when(customerRepository.save(any(Customer.class))).thenAnswer(inv -> {
            Customer c = inv.getArgument(0);
            c.setId(42L);
            return c;
        });

        CustomerResponseDto dto = service.getCurrentCustomerProfile();
        assertThat(dto.getId()).isEqualTo(42L);
        assertThat(dto.getEmail()).isEqualTo("auqui@sistemacafe.com");
        assertThat(dto.getTier()).isEqualTo(CustomerTier.BRONZE);
    }

    @Test
    void getCustomerByEmail_deniesCrossCustomerReadAntiIdor() {
        authenticateCustomer("Auqui", "auqui@sistemacafe.com");
        CustomerServiceImpl service = new CustomerServiceImpl(customerRepository, customerMapper);
        service.setUserRepository(userRepository);

        assertThatThrownBy(() -> service.getCustomerByEmail("otra@persona.com"))
                .isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void getOrderById_deniesCrossCustomerOrderReadAntiIdor() {
        authenticateCustomer("Auqui", "auqui@sistemacafe.com");
        OrderServiceImpl service = new OrderServiceImpl(orderRepository, customerRepository, productRepository, orderMapper);
        service.setUserRepository(userRepository);

        Customer otherCustomer = Customer.builder().id(99L).email("otro@cliente.com").build();
        Order otherOrder = Order.builder().id(77L).orderNumber("ORD-99").customer(otherCustomer).build();
        when(orderRepository.findById(77L)).thenReturn(Optional.of(otherOrder));

        assertThatThrownBy(() -> service.getOrderById(77L))
                .isInstanceOf(AccessDeniedException.class);
    }
}
