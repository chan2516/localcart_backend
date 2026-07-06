package com.localcart.dto.order;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.util.List;

@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class VendorOrderDto {

    private Long id;
    private String orderNumber;
    private String status;
    private String createdAt;

    private String customerEmail;
    private String shippingAddressLine;
    private String shippingCity;
    private String shippingState;
    private String shippingZipCode;

    private List<OrderItemDto> items;
    private BigDecimal vendorSubtotal;
    private BigDecimal orderTotal;
    private String trackingNumber;
    private String shippedAt;
    private String deliveredAt;
}
