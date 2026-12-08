package com.expensetracker.dto;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * Expense as returned by the API.
 *
 * @param budgetWarning non-null only when the category is over its monthly budget after
 *                      a create/update; always null for reads
 */
public record ExpenseResponse(
        Long id,
        BigDecimal amount,
        Long categoryId,
        String categoryName,
        String description,
        LocalDate expenseDate,
        String budgetWarning) {
}
