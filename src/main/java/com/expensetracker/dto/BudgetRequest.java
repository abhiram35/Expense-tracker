package com.expensetracker.dto;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

import java.math.BigDecimal;

/**
 * Request body for creating or replacing a monthly category budget (upsert).
 */
public record BudgetRequest(
        @NotNull Long categoryId,
        @Min(2000) @Max(2100) int year,
        @Min(1) @Max(12) int month,
        @NotNull @DecimalMin("0.01") BigDecimal limitAmount) {
}
