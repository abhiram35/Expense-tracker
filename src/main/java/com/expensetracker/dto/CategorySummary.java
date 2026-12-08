package com.expensetracker.dto;

import java.math.BigDecimal;

/**
 * Per-category line of a monthly report.
 *
 * @param budget    monthly limit, null when the user has no budget for this category
 * @param remaining budget - total, null when there is no budget
 */
public record CategorySummary(
        Long categoryId,
        String categoryName,
        BigDecimal total,
        BigDecimal budget,
        BigDecimal remaining,
        boolean exceeded,
        long count) {
}
