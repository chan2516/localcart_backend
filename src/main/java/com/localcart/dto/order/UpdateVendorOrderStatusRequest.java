package com.localcart.dto.order;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class UpdateVendorOrderStatusRequest {

    @NotBlank(message = "Status is required")
    private String status;

    @Size(max = 100, message = "Tracking number must be at most 100 characters")
    private String trackingNumber;
}
