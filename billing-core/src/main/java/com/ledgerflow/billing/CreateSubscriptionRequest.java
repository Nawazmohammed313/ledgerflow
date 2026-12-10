package com.ledgerflow.billing;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;

public record CreateSubscriptionRequest(
    @NotBlank String customerId, @NotBlank String planCode, @Min(1) int quantity) {}
