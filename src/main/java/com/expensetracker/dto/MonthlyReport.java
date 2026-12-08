package com.expensetracker.dto;

import java.math.BigDecimal;
import java.util.List;

/** Spending report for one calendar month, categories sorted by total descending. */
public record MonthlyReport(
        int year,
        int month,
        BigDecimal total,
        long expenseCount,
        List<CategorySummary> byCategory) {
}
