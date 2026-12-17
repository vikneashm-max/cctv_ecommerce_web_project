package com.backend.cctvecommerce.service.user;

import com.backend.cctvecommerce.dto.user.OrderResponse;
import com.backend.cctvecommerce.dto.user.PlaceOrderRequest;
import com.backend.cctvecommerce.entity.CartItem;
import com.backend.cctvecommerce.entity.Order;
import com.backend.cctvecommerce.entity.OrderItem;
import com.backend.cctvecommerce.entity.Product;
import com.backend.cctvecommerce.entity.User;
import com.backend.cctvecommerce.exception.ResourceNotFoundException;
import com.backend.cctvecommerce.repository.CartItemRepository;
import com.backend.cctvecommerce.repository.OrderRepository;
import com.backend.cctvecommerce.repository.ProductRepository;
import com.backend.cctvecommerce.repository.UserRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

@Service
@Transactional
public class UserOrderService {

    @Autowired
    private OrderRepository orderRepository;

    @Autowired
    private CartItemRepository cartItemRepository;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private ProductRepository productRepository;

    private User getCurrentUser() {
        String email = SecurityContextHolder.getContext().getAuthentication().getName();
        User user = null;
        if (email != null && !email.trim().isEmpty()) {
            List<User> matches = userRepository.findAllMatchingEmail(email.trim());
            if (matches != null && !matches.isEmpty()) {
                user = matches.get(0);
            } else {
                user = userRepository.findByEmail(email);
            }
        }
        if (user == null) {
            throw new ResourceNotFoundException("Logged in user not found.");
        }
        return user;
    }

    private record OrderLine(Product product, int quantity) {}

    private List<OrderLine> resolveOrderLines(User user, PlaceOrderRequest request) {
        List<PlaceOrderRequest.OrderItemRequest> requestedItems = request.getItems();
        if (requestedItems != null && !requestedItems.isEmpty()) {
            Map<Long, Integer> mergedQuantities = new LinkedHashMap<>();
            for (PlaceOrderRequest.OrderItemRequest item : requestedItems) {
                if (item == null || item.getProductId() == null) {
                    throw new IllegalArgumentException("Product id is required for each order item");
                }
                int qty = item.getQuantity() != null ? item.getQuantity() : 0;
                if (qty <= 0) {
                    throw new IllegalArgumentException("Quantity must be at least 1");
                }
                Long productId = item.getProductId();
                Integer existingQty = mergedQuantities.get(productId);
                mergedQuantities.put(productId, (existingQty != null ? existingQty : 0) + qty);
            }

            List<OrderLine> lines = new ArrayList<>();
            for (Map.Entry<Long, Integer> entry : mergedQuantities.entrySet()) {
                Long productId = java.util.Objects.requireNonNull(entry.getKey());
                Product product = productRepository.findById(productId)
                        .orElseThrow(() -> new ResourceNotFoundException("Product not found with id: " + productId));
                lines.add(new OrderLine(product, entry.getValue()));
            }
            return lines;
        }

        List<CartItem> cartItems = cartItemRepository.findByUser(user);
        if (cartItems.isEmpty()) {
            throw new IllegalArgumentException("Cannot place order with an empty cart");
        }

        List<OrderLine> lines = new ArrayList<>();
        for (CartItem cartItem : cartItems) {
            int qty = cartItem.getQuantity() != null ? cartItem.getQuantity() : 0;
            if (qty <= 0) {
                throw new IllegalArgumentException("Quantity must be at least 1");
            }
            lines.add(new OrderLine(cartItem.getProduct(), qty));
        }
        return lines;
    }

    public OrderResponse placeOrder(PlaceOrderRequest request) {
        User user = getCurrentUser();
        String clientOrderKey = request.getClientOrderKey() != null && !request.getClientOrderKey().trim().isEmpty()
                ? request.getClientOrderKey().trim()
                : null;

        if (clientOrderKey != null) {
            Optional<Order> existingOrder = orderRepository.findByClientOrderKeyAndUser(clientOrderKey, user);
            if (existingOrder.isPresent()) {
                return convertToResponse(existingOrder.get());
            }
        }

        List<OrderLine> lines = resolveOrderLines(user, request);

        Order order = new Order();
        order.setUser(user);
        order.setStatus("PENDING");
        order.setShippingAddress(request.getShippingAddress().trim());
        order.setCity(request.getCity().trim());
        order.setState(request.getState().trim());
        order.setPostalCode(request.getPostalCode().trim());
        order.setCountry(request.getCountry().trim());
        order.setPhoneNumber(request.getPhoneNumber().trim());
        order.setClientOrderKey(clientOrderKey);
        order.setOrderDate(LocalDateTime.now());

        double totalAmount = 0;
        List<OrderItem> orderItems = new ArrayList<>();

        for (OrderLine line : lines) {
            Product product = line.product();
            int qty = line.quantity();
            int currentStock = product.getStock() != null ? product.getStock() : 0;
            if (currentStock < qty) {
                throw new IllegalArgumentException("Insufficient stock for product: " + product.getName());
            }

            // Deduct stock
            product.setStock(currentStock - qty);
            productRepository.save(product);

            double unitPrice = product.getPrice() != null ? product.getPrice() : 0.0;
            OrderItem orderItem = new OrderItem();
            orderItem.setOrder(order);
            orderItem.setProduct(product);
            orderItem.setQuantity(qty);
            orderItem.setPrice(unitPrice);
            orderItems.add(orderItem);

            totalAmount += unitPrice * qty;
        }

        order.setOrderItems(orderItems);
        order.setTotalAmount(totalAmount);

        Order savedOrder = orderRepository.save(order);

        // Clear the user's persisted cart if any
        cartItemRepository.deleteByUser(user);

        return convertToResponse(savedOrder);
    }

    public List<OrderResponse> getMyOrders() {
        User user = getCurrentUser();
        return orderRepository.findByUserOrderByOrderDateDesc(user).stream()
                .map(this::convertToResponse)
                .collect(Collectors.toList());
    }

    public OrderResponse getOrderById(@org.springframework.lang.NonNull Long id) {
        User user = getCurrentUser();
        Order order = orderRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Order not found with id: " + id));

        if (!order.getUser().getId().equals(user.getId())) {
            throw new AccessDeniedException("You do not have permission to view this order.");
        }

        return convertToResponse(order);
    }

    public OrderResponse cancelOrder(@org.springframework.lang.NonNull Long id) {
        User user = getCurrentUser();
        Order order = orderRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Order not found with id: " + id));

        if (!order.getUser().getId().equals(user.getId())) {
            throw new AccessDeniedException("You do not have permission to cancel this order.");
        }

        if (!"PENDING".equalsIgnoreCase(order.getStatus())) {
            throw new IllegalArgumentException("Only PENDING orders can be cancelled.");
        }

        order.setStatus("CANCELLED");

        // Restore stock
        for (OrderItem item : order.getOrderItems()) {
            Product product = item.getProduct();
            int currentStock = product.getStock() != null ? product.getStock() : 0;
            int qty = item.getQuantity() != null ? item.getQuantity() : 0;
            product.setStock(currentStock + qty);
            productRepository.save(product);
        }

        Order updatedOrder = orderRepository.save(order);
        return convertToResponse(updatedOrder);
    }

    private OrderResponse convertToResponse(Order order) {
        OrderResponse response = new OrderResponse();
        response.setId(order.getId());
        response.setUserId(order.getUser().getId());
        response.setUserEmail(order.getUser().getEmail());
        response.setTotalAmount(order.getTotalAmount());
        response.setStatus(order.getStatus());
        response.setShippingAddress(order.getShippingAddress());
        response.setCity(order.getCity());
        response.setState(order.getState());
        response.setPostalCode(order.getPostalCode());
        response.setCountry(order.getCountry());
        response.setPhoneNumber(order.getPhoneNumber());
        response.setOrderDate(order.getOrderDate());

        List<OrderResponse.OrderItemResponse> items = order.getOrderItems().stream()
                .map(item -> new OrderResponse.OrderItemResponse(
                        item.getId(),
                        item.getProduct().getId(),
                        item.getProduct().getName(),
                        item.getProduct().getImageUrl(),
                        item.getQuantity(),
                        item.getPrice()
                ))
                .collect(Collectors.toList());

        response.setItems(items);
        return response;
    }
}
