package com.expensetracker.dto;

import java.math.BigDecimal;

/**
 * Budget with the amount already spent in its month.
 *
 * @param remaining limitAmount - spent (negative when exceeded)
 * @param exceeded  true when spent is strictly greater than limitAmount
 */
public record BudgetResponse(
        Long id,
        Long categoryId,
        String categoryName,
        int year,
        int month,
        BigDecimal limitAmount,
        BigDecimal spent,
        BigDecimal remaining,
        boolean exceeded) {
}
