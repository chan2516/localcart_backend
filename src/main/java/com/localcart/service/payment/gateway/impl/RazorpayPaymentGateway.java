package com.localcart.service.payment.gateway.impl;

import com.localcart.dto.payment.PaymentRequest;
import com.localcart.exception.PaymentGatewayException;
import com.localcart.service.payment.gateway.PaymentGateway;
import com.localcart.service.payment.gateway.PaymentGatewayResponse;
import com.localcart.service.payment.gateway.PaymentMethodDetails;
import com.razorpay.Order;
import com.razorpay.Payment;
import com.razorpay.RazorpayClient;
import com.razorpay.RazorpayException;
import com.razorpay.Refund;
import com.razorpay.Utils;
import lombok.extern.slf4j.Slf4j;
import org.json.JSONObject;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;

/**
 * Razorpay payment gateway (test/live keys from RAZORPAY_KEY_ID / RAZORPAY_KEY_SECRET).
 */
@Slf4j
@Component("razorpayPaymentGateway")
@ConditionalOnProperty(name = "payment.razorpay.enabled", havingValue = "true")
public class RazorpayPaymentGateway implements PaymentGateway {

    @Value("${payment.razorpay.key-id:}")
    private String keyId;

    @Value("${payment.razorpay.key-secret:}")
    private String keySecret;

    @Value("${payment.razorpay.webhook-secret:}")
    private String webhookSecret;

    @Value("${payment.default-currency:INR}")
    private String defaultCurrency;

    @Override
    public PaymentGatewayResponse initializePayment(PaymentRequest request) throws Exception {
        validateCredentials();

        String currency = resolveCurrency(request.getCurrency());
        long amountMinor = toMinorUnits(request.getAmount(), currency);

        RazorpayClient client = new RazorpayClient(keyId, keySecret);

        JSONObject orderRequest = new JSONObject();
        orderRequest.put("amount", amountMinor);
        orderRequest.put("currency", currency);
        orderRequest.put("receipt", request.getOrderNumber());
        orderRequest.put("payment_capture", 1);

        JSONObject notes = new JSONObject();
        notes.put("order_number", request.getOrderNumber());
        if (request.getDescription() != null) {
            notes.put("description", request.getDescription());
        }
        orderRequest.put("notes", notes);

        Order order = client.orders.create(orderRequest);
        String razorpayOrderId = order.get("id");

        log.info("Razorpay order created: {} for {}", razorpayOrderId, request.getOrderNumber());

        JSONObject metadata = new JSONObject();
        metadata.put("razorpayOrderId", razorpayOrderId);
        metadata.put("razorpayKeyId", keyId);
        metadata.put("amountMinor", amountMinor);
        metadata.put("currency", currency);

        return PaymentGatewayResponse.builder()
                .transactionId(razorpayOrderId)
                .status("PENDING")
                .amount(request.getAmount())
                .currency(currency)
                .paymentMethod(request.getPaymentMethod())
                .processedAt(LocalDateTime.now())
                .metadata(metadata.toString())
                .build();
    }

    @Override
    public PaymentGatewayResponse processPayment(String transactionId, PaymentRequest request) throws Exception {
        validateCredentials();

        JSONObject metadata = parseMetadata(request.getMetadataJson());
        String paymentId = metadata.optString("razorpayPaymentId", metadata.optString("razorpay_payment_id", ""));
        String orderId = metadata.optString("razorpayOrderId", metadata.optString("razorpay_order_id", transactionId));
        String signature = metadata.optString("razorpaySignature", metadata.optString("razorpay_signature", ""));

        if (paymentId.isBlank() || orderId.isBlank() || signature.isBlank()) {
            throw new PaymentGatewayException(
                    "Missing Razorpay payment confirmation fields (payment id, order id, signature)",
                    "RAZORPAY_CONFIRMATION_INCOMPLETE"
            );
        }

        JSONObject signaturePayload = new JSONObject();
        signaturePayload.put("razorpay_order_id", orderId);
        signaturePayload.put("razorpay_payment_id", paymentId);
        signaturePayload.put("razorpay_signature", signature);

        boolean valid = Utils.verifyPaymentSignature(signaturePayload, keySecret);
        if (!valid) {
            throw new PaymentGatewayException("Invalid Razorpay payment signature", "RAZORPAY_SIGNATURE_INVALID");
        }

        RazorpayClient client = new RazorpayClient(keyId, keySecret);
        Payment payment = client.payments.fetch(paymentId);
        String status = payment.get("status");

        if (!"captured".equalsIgnoreCase(status) && !"authorized".equalsIgnoreCase(status)) {
            return PaymentGatewayResponse.builder()
                    .transactionId(orderId)
                    .status("FAILED")
                    .errorCode("RAZORPAY_PAYMENT_NOT_CAPTURED")
                    .errorMessage("Payment status: " + status)
                    .processedAt(LocalDateTime.now())
                    .build();
        }

        String method = payment.has("method") ? payment.get("method") : request.getPaymentMethod();
        String last4 = extractLastFour(payment);

        return PaymentGatewayResponse.builder()
                .transactionId(orderId)
                .status("SUCCESS")
                .statusCode(status)
                .amount(request.getAmount())
                .currency(resolveCurrency(request.getCurrency()))
                .paymentMethod(method)
                .maskedPaymentDetails(last4 != null ? "****" + last4 : "razorpay")
                .authorizationCode(paymentId)
                .processedAt(LocalDateTime.now())
                .metadata(metadata.toString())
                .build();
    }

    @Override
    public PaymentGatewayResponse verifyPayment(String transactionId) throws Exception {
        validateCredentials();

        RazorpayClient client = new RazorpayClient(keyId, keySecret);
        Order order = client.orders.fetch(transactionId);
        String status = order.get("status");

        boolean paid = "paid".equalsIgnoreCase(status);
        return PaymentGatewayResponse.builder()
                .transactionId(transactionId)
                .status(paid ? "SUCCESS" : "PENDING")
                .statusCode(status)
                .processedAt(LocalDateTime.now())
                .build();
    }

    @Override
    public PaymentGatewayResponse refundPayment(String transactionId, BigDecimal refundAmount, String reason) throws Exception {
        validateCredentials();

        RazorpayClient client = new RazorpayClient(keyId, keySecret);
        String currency = resolveCurrency(defaultCurrency);
        long refundMinor = toMinorUnits(refundAmount, currency);

        JSONObject refundRequest = new JSONObject();
        refundRequest.put("amount", refundMinor);
        if (reason != null && !reason.isBlank()) {
            refundRequest.put("notes", new JSONObject().put("reason", reason));
        }

        Refund refund = client.payments.refund(transactionId, refundRequest);

        return PaymentGatewayResponse.builder()
                .transactionId(transactionId)
                .refundId(refund.get("id"))
                .refundAmount(refundAmount)
                .refundStatus("SUCCESS")
                .processedAt(LocalDateTime.now())
                .build();
    }

    @Override
    public String tokenizeCard(String cardNumber, String expiryMonth, String expiryYear, String cvv) {
        throw new PaymentGatewayException("Saved cards are not supported for Razorpay in this flow", "RAZORPAY_TOKENIZE_UNSUPPORTED");
    }

    @Override
    public PaymentGatewayResponse chargeToken(String token, BigDecimal amount, String currency, String description) {
        throw new PaymentGatewayException("Token charges are not supported for Razorpay in this flow", "RAZORPAY_TOKEN_CHARGE_UNSUPPORTED");
    }

    @Override
    public PaymentMethodDetails getPaymentMethodDetails(String transactionId) throws Exception {
        return PaymentMethodDetails.builder()
                .type("RAZORPAY")
                .maskedValue("razorpay")
                .build();
    }

    @Override
    public boolean isHealthy() {
        try {
            validateCredentials();
            new RazorpayClient(keyId, keySecret);
            return true;
        } catch (Exception ex) {
            log.warn("Razorpay health check failed: {}", ex.getMessage());
            return false;
        }
    }

    public boolean verifyWebhookSignature(String payload, String signature) {
        if (webhookSecret == null || webhookSecret.isBlank()) {
            log.warn("RAZORPAY_WEBHOOK_SECRET is not configured; skipping webhook signature verification");
            return false;
        }
        try {
            return Utils.verifyWebhookSignature(payload, signature, webhookSecret);
        } catch (Exception ex) {
            log.error("Razorpay webhook signature verification failed", ex);
            return false;
        }
    }

    public String getPublicKeyId() {
        return keyId;
    }

    private void validateCredentials() {
        if (keyId == null || keyId.isBlank() || keySecret == null || keySecret.isBlank()) {
            throw new PaymentGatewayException("Razorpay API credentials are not configured", "RAZORPAY_NOT_CONFIGURED");
        }
    }

    private String resolveCurrency(String currency) {
        if (currency != null && !currency.isBlank()) {
            return currency.trim().toUpperCase();
        }
        return defaultCurrency != null ? defaultCurrency.trim().toUpperCase() : "INR";
    }

    private long toMinorUnits(BigDecimal amount, String currency) {
        BigDecimal normalized = amount.setScale(2, RoundingMode.HALF_UP);
        return normalized.multiply(BigDecimal.valueOf(100)).longValue();
    }

    private JSONObject parseMetadata(String metadataJson) {
        if (metadataJson == null || metadataJson.isBlank()) {
            return new JSONObject();
        }
        return new JSONObject(metadataJson);
    }

    private String extractLastFour(Payment payment) {
        try {
            if (payment.has("card")) {
                Object cardValue = payment.get("card");
                if (cardValue instanceof JSONObject card && card.has("last4")) {
                    return card.getString("last4");
                }
            }
        } catch (Exception ignored) {
            // optional display field
        }
        return null;
    }
}
