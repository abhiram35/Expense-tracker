package com.expensetracker.dto;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PastOrPresent;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * Request body for creating or updating an expense.
 *
 * @param amount      positive amount with at most 10 integer and 2 fraction digits
 * @param categoryId  id of an existing category
 * @param description optional free text, max 255 characters
 * @param expenseDate day the money was spent (not in the future)
 */
public record ExpenseRequest(
        @NotNull @DecimalMin("0.01") @Digits(integer = 10, fraction = 2) BigDecimal amount,
        @NotNull Long categoryId,
        @Size(max = 255) String description,
        @NotNull @PastOrPresent LocalDate expenseDate) {
}
