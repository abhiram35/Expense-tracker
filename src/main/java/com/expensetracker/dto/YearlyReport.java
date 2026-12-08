package com.expensetracker.dto;

import java.math.BigDecimal;
import java.util.Map;

/** Spending report for one calendar year; monthlyTotals always has keys 1..12. */
public record YearlyReport(int year, BigDecimal total, Map<Integer, BigDecimal> monthlyTotals) {
}
