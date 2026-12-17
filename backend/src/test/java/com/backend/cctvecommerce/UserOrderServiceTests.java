package com.backend.cctvecommerce;

import com.backend.cctvecommerce.dto.user.OrderResponse;
import com.backend.cctvecommerce.dto.user.PlaceOrderRequest;
import com.backend.cctvecommerce.entity.CartItem;
import com.backend.cctvecommerce.entity.Order;
import com.backend.cctvecommerce.entity.OrderItem;
import com.backend.cctvecommerce.entity.Product;
import com.backend.cctvecommerce.entity.User;
import com.backend.cctvecommerce.repository.CartItemRepository;
import com.backend.cctvecommerce.repository.OrderRepository;
import com.backend.cctvecommerce.repository.ProductRepository;
import com.backend.cctvecommerce.repository.UserRepository;
import com.backend.cctvecommerce.service.user.UserOrderService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class UserOrderServiceTests {

    @Mock
    private OrderRepository orderRepository;

    @Mock
    private CartItemRepository cartItemRepository;

    @Mock
    private UserRepository userRepository;

    @Mock
    private ProductRepository productRepository;

    @InjectMocks
    private UserOrderService userOrderService;

    private User user;
    private Product product;

    @BeforeEach
    void setUp() {
        user = new User();
        user.setId(1L);
        user.setEmail("buyer@example.com");

        product = new Product();
        product.setId(10L);
        product.setName("4K Dome Camera");
        product.setPrice(2500.0);
        product.setStock(5);
        product.setImageUrl("https://example.com/cam.jpg");

        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken("buyer@example.com", null, List.of())
        );
        when(userRepository.findAllMatchingEmail("buyer@example.com")).thenReturn(List.of(user));
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    private PlaceOrderRequest baseRequest() {
        PlaceOrderRequest req = new PlaceOrderRequest();
        req.setShippingAddress("123 Main St");
        req.setCity("Chennai");
        req.setState("TN");
        req.setPostalCode("600001");
        req.setCountry("India");
        req.setPhoneNumber("9876543210");
        return req;
    }

    @Test
    void placeOrderWithExplicitItemsMergesDuplicatesDeductsStockAndClearsCart() {
        PlaceOrderRequest req = baseRequest();
        req.setClientOrderKey("order-key-1");

        PlaceOrderRequest.OrderItemRequest item1 = new PlaceOrderRequest.OrderItemRequest();
        item1.setProductId(10L);
        item1.setQuantity(1);
        PlaceOrderRequest.OrderItemRequest item2 = new PlaceOrderRequest.OrderItemRequest();
        item2.setProductId(10L);
        item2.setQuantity(2);
        req.setItems(List.of(item1, item2));

        when(orderRepository.findByClientOrderKeyAndUser("order-key-1", user)).thenReturn(Optional.empty());
        when(productRepository.findById(10L)).thenReturn(Optional.of(product));
        when(orderRepository.save(any(Order.class))).thenAnswer(inv -> {
            Order o = inv.getArgument(0);
            o.setId(100L);
            return o;
        });

        OrderResponse response = userOrderService.placeOrder(req);

        assertEquals(100L, response.getId());
        assertEquals("PENDING", response.getStatus());
        assertEquals(7500.0, response.getTotalAmount());
        assertEquals(2, product.getStock());
        assertEquals(1, response.getItems().size());
        assertEquals(3, response.getItems().get(0).getQuantity());
        verify(cartItemRepository).deleteByUser(user);
        verify(cartItemRepository, never()).findByUser(any());
    }

    @Test
    void placeOrderWithDuplicateClientOrderKeyReturnsExistingOrderIdempotently() {
        PlaceOrderRequest req = baseRequest();
        req.setClientOrderKey("order-key-dup");

        Order existing = new Order();
        existing.setId(55L);
        existing.setUser(user);
        existing.setStatus("PENDING");
        existing.setTotalAmount(2500.0);
        existing.setOrderDate(LocalDateTime.now());
        OrderItem orderItem = new OrderItem();
        orderItem.setId(1L);
        orderItem.setOrder(existing);
        orderItem.setProduct(product);
        orderItem.setQuantity(1);
        orderItem.setPrice(2500.0);
        existing.setOrderItems(List.of(orderItem));

        when(orderRepository.findByClientOrderKeyAndUser("order-key-dup", user)).thenReturn(Optional.of(existing));

        OrderResponse response = userOrderService.placeOrder(req);

        assertEquals(55L, response.getId());
        verify(orderRepository, never()).save(any());
        verify(productRepository, never()).save(any());
        verify(cartItemRepository, never()).deleteByUser(any());
    }

    @Test
    void placeOrderWithoutExplicitItemsFallsBackToPersistedCart() {
        CartItem cartItem = new CartItem();
        cartItem.setId(7L);
        cartItem.setUser(user);
        cartItem.setProduct(product);
        cartItem.setQuantity(2);

        when(cartItemRepository.findByUser(user)).thenReturn(List.of(cartItem));
        when(orderRepository.save(any(Order.class))).thenAnswer(inv -> {
            Order o = inv.getArgument(0);
            o.setId(101L);
            return o;
        });

        OrderResponse response = userOrderService.placeOrder(baseRequest());

        assertEquals(101L, response.getId());
        assertEquals(5000.0, response.getTotalAmount());
        assertEquals(3, product.getStock());
        verify(cartItemRepository).deleteByUser(user);
    }

    @Test
    void placeOrderFailsCleanlyWhenStockIsNullOrInsufficient() {
        product.setStock(null);
        PlaceOrderRequest req = baseRequest();
        PlaceOrderRequest.OrderItemRequest item = new PlaceOrderRequest.OrderItemRequest();
        item.setProductId(10L);
        item.setQuantity(1);
        req.setItems(List.of(item));

        when(productRepository.findById(10L)).thenReturn(Optional.of(product));

        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class, () -> userOrderService.placeOrder(req));
        assertTrue(ex.getMessage().contains("Insufficient stock"));
        verify(orderRepository, never()).save(any());
    }
}
