package com.localcart.dto.order;

import com.localcart.dto.payment.PaymentResponse;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * Response for POST /api/v1/cart/checkout.
 * COD orders return order only; online orders include a pending payment to confirm.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class CheckoutResponse {

    private OrderDto order;
    private PaymentResponse payment;
    private boolean requiresPaymentConfirmation;
    private String gatewayProvider;
    private String paymentMethod;
}
