package org.example.dto;

import jakarta.validation.constraints.*;

import java.math.BigDecimal;

public record DisbursalRequest(
        @NotBlank(message = "Source account number is required")
        @Size(max = 32)
        String sourceAccountNumber,

        @NotBlank(message = "Destination account number is required")
        @Size(max = 32)
        String destinationAccountNumber,

        @NotNull(message = "Amount is required")
        @DecimalMin(value = "1.00", message = "Minimum disbursal amount is 1.00")
        @Digits(integer = 15, fraction = 4, message = "Amount supports up to 4 decimal places")
        BigDecimal amount,

        @NotBlank(message = "Currency is required")
        @Pattern(regexp = "^[A-Z]{3}$", message = "Currency must be a 3-letter ISO code (e.g., INR)")
        String currency
) {
}