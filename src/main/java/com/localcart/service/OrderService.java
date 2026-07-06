package com.localcart.service;

import com.localcart.dto.order.CreateOrderRequest;
import com.localcart.dto.order.OrderDto;
import com.localcart.dto.order.OrderItemDto;
import com.localcart.dto.order.UpdateVendorOrderStatusRequest;
import com.localcart.dto.order.VendorOrderDto;
import com.localcart.entity.*;
import com.localcart.entity.enums.OrderStatus;
import com.localcart.repository.*;
import com.localcart.exception.PaymentException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Order Service
 * Handles order operations: create, retrieve, status tracking, cancellation
 */
@Slf4j
@Service
@RequiredArgsConstructor
@Transactional
public class OrderService {
    
    private static final Map<OrderStatus, Set<OrderStatus>> VENDOR_STATUS_TRANSITIONS = Map.of(
            OrderStatus.PENDING, EnumSet.of(OrderStatus.PROCESSING),
            OrderStatus.PAYMENT_CONFIRMED, EnumSet.of(OrderStatus.PROCESSING),
            OrderStatus.PROCESSING, EnumSet.of(OrderStatus.SHIPPED),
            OrderStatus.SHIPPED, EnumSet.of(OrderStatus.DELIVERED)
    );

    private final OrderRepository orderRepository;
    private final UserRepository userRepository;
    private final AddressRepository addressRepository;
    private final CartRepository cartRepository;
    private final CartItemRepository cartItemRepository;
    private final CouponService couponService;
    private final ProductImageService productImageService;
    private final WebhookService webhookService;
    
    /**
     * Get user's orders (paginated)
     */
    @Transactional(readOnly = true)
    public Page<Order> getUserOrders(Long userId, Pageable pageable) {
        log.info("Fetching orders for user: {}", userId);
        return orderRepository.findByUserId(userId, pageable);
    }
    /**
     * Get user's orders by status (paginated)
     */
    @Transactional(readOnly = true)
    public Page<Order> getUserOrdersByStatus(Long userId, OrderStatus status, Pageable pageable) {
        log.info("Fetching orders for user: {}, status: {}", userId, status);
        return orderRepository.findByUserIdAndStatus(userId, status, pageable);
    }
    
    /**
     * Get order by ID for user (ownership check)
     */
    @Transactional(readOnly = true)
    public Order getUserOrderById(Long userId, Long orderId) {
        Order order = getOrderById(orderId);
        if (!order.getUser().getId().equals(userId)) {
            throw new PaymentException("Order does not belong to this user", "UNAUTHORIZED");
        }
        return order;
    }
    
    /**
     * Get order by ID
     */
    @Transactional(readOnly = true)
    public Order getOrderById(Long id) {
        log.info("Fetching order: {}", id);
        return orderRepository.findById(id)
                .orElseThrow(() -> new PaymentException("Order not found", "ORDER_NOT_FOUND"));
    }
    
    /**
     * Create new order from cart
     */
    public Order createOrder(Long userId, CreateOrderRequest request) {
        log.info("Creating order for user: {}", userId);
        
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new PaymentException("User not found", "USER_NOT_FOUND"));
        
        // Get shipping and billing addresses
        Address shippingAddress = addressRepository.findById(request.getShippingAddressId())
                .orElseThrow(() -> new PaymentException("Shipping address not found", "ADDRESS_NOT_FOUND"));
        
        Address billingAddress = addressRepository.findById(request.getBillingAddressId())
                .orElseThrow(() -> new PaymentException("Billing address not found", "ADDRESS_NOT_FOUND"));
        
        // Verify addresses belong to user
        if (!shippingAddress.getUser().getId().equals(userId) || !billingAddress.getUser().getId().equals(userId)) {
            throw new PaymentException("Addresses do not belong to this user", "UNAUTHORIZED");
        }
        
        // Get user's cart
        Cart cart = cartRepository.findByUserIdWithItems(userId)
                .orElseThrow(() -> new PaymentException("Cart not found", "CART_NOT_FOUND"));
        
        if (cart.getItems().isEmpty()) {
            throw new PaymentException("Cart is empty", "EMPTY_CART");
        }
        
        // Calculate totals
        BigDecimal subtotal = calculateSubtotal(cart);
        BigDecimal tax = calculateTax(subtotal);
        BigDecimal shippingFee = calculateShippingFee(subtotal);
        BigDecimal discount = BigDecimal.ZERO;
        if (request.getCouponCode() != null && !request.getCouponCode().isBlank()) {
            discount = couponService.applyCoupon(request.getCouponCode(), subtotal);
        }
        BigDecimal total = subtotal.add(tax).add(shippingFee).subtract(discount);
        
        // Create order
        Order order = Order.builder()
                .orderNumber(generateOrderNumber())
                .user(user)
                .status(OrderStatus.PENDING)
                .subtotal(subtotal)
                .tax(tax)
                .shippingFee(shippingFee)
                .discount(discount)
                .total(total)
                .shippingAddress(shippingAddress)
                .billingAddress(billingAddress)
                .notes(request.getNotes())
                .build();
        
        // Create order items from cart
        for (CartItem cartItem : cart.getItems()) {
            Product product = cartItem.getProduct();
            
            // Verify stock
            if (product.getStock() < cartItem.getQuantity()) {
                throw new PaymentException("Insufficient stock for product: " + product.getName(), "INSUFFICIENT_STOCK");
            }
            
            BigDecimal unitPrice = product.getDiscountPrice() != null ? product.getDiscountPrice() : product.getPrice();
            BigDecimal itemSubtotal = unitPrice.multiply(BigDecimal.valueOf(cartItem.getQuantity()));
            
            OrderItem orderItem = OrderItem.builder()
                    .order(order)
                    .product(product)
                    .vendor(product.getVendor())
                    .productName(product.getName())
                    .unitPrice(unitPrice)
                    .quantity(cartItem.getQuantity())
                    .subtotal(itemSubtotal)
                    .build();
            
            order.getItems().add(orderItem);
            
            // Reduce stock
            product.setStock(product.getStock() - cartItem.getQuantity());
        }
        
        Order savedOrder = orderRepository.save(order);
        
        // Clear cart
        cartItemRepository.deleteByCartId(cart.getId());
        cart.getItems().clear();
        
        log.info("Order created successfully: {}", savedOrder.getOrderNumber());
        
        // Trigger webhook for n8n automation
        webhookService.triggerOrderCreated(savedOrder);
        
        return savedOrder;
    }
    
    /**
     * Get order by order number
     */
    @Transactional(readOnly = true)
    public Order getOrderByNumber(String orderNumber) {
        log.info("Fetching order by number: {}", orderNumber);
        return orderRepository.findByOrderNumber(orderNumber)
                .orElseThrow(() -> new PaymentException("Order not found", "ORDER_NOT_FOUND"));
    }
    
    /**
     * Update order status
     */
    public Order updateOrderStatus(Long orderId, OrderStatus newStatus) {
        log.info("Updating order {} status to {}", orderId, newStatus);
        
        Order order = orderRepository.findById(orderId)
                .orElseThrow(() -> new PaymentException("Order not found", "ORDER_NOT_FOUND"));
        
        OrderStatus previousStatus = order.getStatus();
        order.setStatus(newStatus);
        
        // Update timestamps based on status
        switch (newStatus) {
            case SHIPPED:
                order.setShippedAt(LocalDateTime.now());
                break;
            case DELIVERED:
                order.setDeliveredAt(LocalDateTime.now());
                // Trigger review request after 7 days
                break;
            case CANCELLED:
                order.setCancelledAt(LocalDateTime.now());
                break;
        }
        
        Order savedOrder = orderRepository.save(order);
        
        // Trigger webhook for status change
        webhookService.triggerOrderStatusChanged(savedOrder, previousStatus.name());
        
        return savedOrder;
    }
    
    /**
     * Cancel order (only if pending or payment confirmed)
     */
    public Order cancelOrder(Long orderId, Long userId, String reason) {
        log.info("Cancelling order: {}, reason: {}", orderId, reason);
        
        Order order = orderRepository.findById(orderId)
                .orElseThrow(() -> new PaymentException("Order not found", "ORDER_NOT_FOUND"));
        
        // Verify ownership
        if (!order.getUser().getId().equals(userId)) {
            throw new PaymentException("Order does not belong to this user", "UNAUTHORIZED");
        }
        
        // Validate order can be cancelled
        if (order.getStatus() != OrderStatus.PENDING && order.getStatus() != OrderStatus.PAYMENT_CONFIRMED) {
            throw new PaymentException("Order cannot be cancelled in current status", "INVALID_STATUS");
        }
        
        order.setStatus(OrderStatus.CANCELLED);
        order.setCancelledAt(LocalDateTime.now());
        order.setCancellationReason(reason);
        
        // Restore stock
        for (OrderItem item : order.getItems()) {
            Product product = item.getProduct();
            product.setStock(product.getStock() + item.getQuantity());
        }
        
        return orderRepository.save(order);
    }

    /**
     * List orders that include at least one item from the vendor.
     */
    @Transactional(readOnly = true)
    public Page<Order> getVendorOrders(Long vendorId, OrderStatus status, Pageable pageable) {
        if (status != null) {
            return orderRepository.findOrdersByVendorIdAndStatus(vendorId, status, pageable);
        }
        return orderRepository.findOrdersByVendorId(vendorId, pageable);
    }

    /**
     * Get a single order scoped to vendor-owned items.
     */
    @Transactional(readOnly = true)
    public Order getVendorOrderById(Long vendorId, Long orderId) {
        return orderRepository.findByIdForVendor(orderId, vendorId)
                .orElseThrow(() -> new PaymentException("Order not found for this vendor", "ORDER_NOT_FOUND"));
    }

    /**
     * Update order fulfillment status on behalf of a vendor.
     * Note: order status is shared across vendors when an order has multiple sellers.
     */
    public Order updateVendorOrderStatus(Long vendorId, Long orderId, UpdateVendorOrderStatusRequest request) {
        Order order = getVendorOrderById(vendorId, orderId);

        if (order.getStatus() == OrderStatus.CANCELLED || order.getStatus() == OrderStatus.REFUNDED) {
            throw new PaymentException("Order cannot be updated in current status", "INVALID_STATUS");
        }

        OrderStatus newStatus;
        try {
            newStatus = OrderStatus.valueOf(request.getStatus().trim().toUpperCase());
        } catch (IllegalArgumentException ex) {
            throw new PaymentException("Invalid order status", "INVALID_STATUS");
        }

        Set<OrderStatus> allowedNextStatuses = VENDOR_STATUS_TRANSITIONS.get(order.getStatus());
        if (allowedNextStatuses == null || !allowedNextStatuses.contains(newStatus)) {
            throw new PaymentException(
                    "Cannot change order status from " + order.getStatus() + " to " + newStatus,
                    "INVALID_STATUS_TRANSITION"
            );
        }

        if (newStatus == OrderStatus.SHIPPED) {
            String trackingNumber = request.getTrackingNumber() != null ? request.getTrackingNumber().trim() : "";
            if (trackingNumber.isBlank()) {
                throw new PaymentException("Tracking number is required when marking an order as shipped", "TRACKING_REQUIRED");
            }
            order.setTrackingNumber(trackingNumber);
        } else if (request.getTrackingNumber() != null && !request.getTrackingNumber().isBlank()) {
            order.setTrackingNumber(request.getTrackingNumber().trim());
        }

        return updateOrderStatus(orderId, newStatus);
    }

    @Transactional(readOnly = true)
    public VendorOrderDto convertToVendorOrderDto(Order order, Long vendorId) {
        List<OrderItemDto> vendorItems = order.getItems().stream()
                .filter(item -> item.getVendor().getId().equals(vendorId))
                .map(this::convertToOrderItemDto)
                .collect(Collectors.toList());

        BigDecimal vendorSubtotal = vendorItems.stream()
                .map(OrderItemDto::getSubtotal)
                .reduce(BigDecimal.ZERO, BigDecimal::add);

        return VendorOrderDto.builder()
                .id(order.getId())
                .orderNumber(order.getOrderNumber())
                .status(order.getStatus().name())
                .createdAt(order.getCreatedAt() != null ? order.getCreatedAt().toString() : null)
                .customerEmail(order.getUser().getEmail())
                .shippingAddressLine(order.getShippingAddress() != null ? order.getShippingAddress().getStreet() : null)
                .shippingCity(order.getShippingAddress() != null ? order.getShippingAddress().getCity() : null)
                .shippingState(order.getShippingAddress() != null ? order.getShippingAddress().getState() : null)
                .shippingZipCode(order.getShippingAddress() != null ? order.getShippingAddress().getZipCode() : null)
                .items(vendorItems)
                .vendorSubtotal(vendorSubtotal)
                .orderTotal(order.getTotal())
                .trackingNumber(order.getTrackingNumber())
                .shippedAt(order.getShippedAt() != null ? order.getShippedAt().toString() : null)
                .deliveredAt(order.getDeliveredAt() != null ? order.getDeliveredAt().toString() : null)
                .build();
    }
    
    /**
     * Convert Order to OrderDto
     */
    @Transactional(readOnly = true)
    public OrderDto convertToDto(Order order) {
        List<OrderItemDto> itemDtos = order.getItems().stream()
                .map(this::convertToOrderItemDto)
                .collect(Collectors.toList());
        
        return OrderDto.builder()
                .id(order.getId())
                .orderNumber(order.getOrderNumber())
                .userId(order.getUser().getId())
                .userEmail(order.getUser().getEmail())
                .items(itemDtos)
                .subtotal(order.getSubtotal())
                .tax(order.getTax())
                .shippingFee(order.getShippingFee())
                .discount(order.getDiscount())
                .total(order.getTotal())
                .shippingAddressId(order.getShippingAddress() != null ? String.valueOf(order.getShippingAddress().getId()) : null)
                .shippingAddressLine(order.getShippingAddress() != null ? order.getShippingAddress().getStreet() : null)
                .shippingCity(order.getShippingAddress() != null ? order.getShippingAddress().getCity() : null)
                .shippingState(order.getShippingAddress() != null ? order.getShippingAddress().getState() : null)
                .shippingCountry(order.getShippingAddress() != null ? order.getShippingAddress().getCountry() : null)
                .shippingZipCode(order.getShippingAddress() != null ? order.getShippingAddress().getZipCode() : null)
                .status(order.getStatus().toString())
                .trackingNumber(order.getTrackingNumber())
                .paymentId(order.getPayment() != null ? order.getPayment().getId() : null)
                .paymentStatus(order.getPayment() != null ? order.getPayment().getStatus().toString() : null)
                .createdAt(order.getCreatedAt() != null ? order.getCreatedAt().toString() : null)
                .shippedAt(order.getShippedAt() != null ? order.getShippedAt().toString() : null)
                .deliveredAt(order.getDeliveredAt() != null ? order.getDeliveredAt().toString() : null)
                .cancelledAt(order.getCancelledAt() != null ? order.getCancelledAt().toString() : null)
                .build();
    }
    
    private OrderItemDto convertToOrderItemDto(OrderItem item) {
        String imageUrl = productImageService.getPrimaryImageUrl(item.getProduct().getId());
        return OrderItemDto.builder()
                .id(item.getId())
                .productId(item.getProduct().getId())
                .productName(item.getProductName())
                .productSlug(item.getProduct().getSlug())
                .imageUrl(imageUrl)
                .priceAtPurchase(item.getUnitPrice())
                .quantity(item.getQuantity())
                .subtotal(item.getSubtotal())
                .vendorId(item.getVendor().getId())
                .vendorName(item.getVendor().getBusinessName())
                .build();
    }
    
    /**
     * Calculate subtotal from cart
     */
    private BigDecimal calculateSubtotal(Cart cart) {
        return cart.getItems().stream()
                .map(item -> {
                    BigDecimal price = item.getProduct().getDiscountPrice() != null 
                            ? item.getProduct().getDiscountPrice() 
                            : item.getProduct().getPrice();
                    return price.multiply(BigDecimal.valueOf(item.getQuantity()));
                })
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }
    
    /**
     * Calculate tax (10% for demo)
     */
    private BigDecimal calculateTax(BigDecimal subtotal) {
        return subtotal.multiply(new BigDecimal("0.10"));
    }
    
    /**
     * Calculate shipping fee (free over $50, else $10)
     */
    private BigDecimal calculateShippingFee(BigDecimal subtotal) {
        if (subtotal.compareTo(new BigDecimal("50.00")) >= 0) {
            return BigDecimal.ZERO;
        }
        return new BigDecimal("10.00");
    }
    
    /**
     * Generate unique order number
     */
    private String generateOrderNumber() {
        String timestamp = java.time.LocalDate.now()
                .format(java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd"));
        String random = UUID.randomUUID().toString().substring(0, 5).toUpperCase();
        return "ORD-" + timestamp + "-" + random;
    }
}
