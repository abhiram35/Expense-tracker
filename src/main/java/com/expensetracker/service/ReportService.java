package com.expensetracker.service;

import com.expensetracker.dto.CategorySummary;
import com.expensetracker.dto.MonthlyReport;
import com.expensetracker.dto.YearlyReport;
import com.expensetracker.entity.Budget;
import com.expensetracker.entity.Expense;
import com.expensetracker.exception.BadRequestException;
import com.expensetracker.repository.BudgetRepository;
import com.expensetracker.repository.ExpenseRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Read-only reports. One query fetches the expenses of the period (category already joined),
 * and the aggregation is done in memory with {@link Collectors#groupingBy}.
 */
@Service
public class ReportService {

    /** Grouping key; a record gives value-based equals/hashCode for free. */
    private record CategoryKey(Long id, String name) {
    }

    /** Result of the downstream collector for one category. */
    private record CategoryTotals(BigDecimal total, long count) {
    }

    private final ExpenseRepository expenseRepository;
    private final BudgetRepository budgetRepository;

    public ReportService(ExpenseRepository expenseRepository, BudgetRepository budgetRepository) {
        this.expenseRepository = expenseRepository;
        this.budgetRepository = budgetRepository;
    }

    /**
     * Builds the report for one month: grand total, and per-category total/count/budget status.
     * Categories that have a budget but no spending are included with a zero total.
     * Categories are sorted by total descending, then by name.
     *
     * @param year  calendar year, defaults to the current one
     * @param month 1..12, defaults to the current one
     * @throws BadRequestException if year/month are invalid
     */
    @Transactional(readOnly = true)
    public MonthlyReport monthly(Long userId, Integer year, Integer month) {
        YearMonth ym = resolveMonth(year, month);
        List<Expense> expenses = expenseRepository.findAllForUserBetween(userId, ym.atDay(1), ym.atEndOfMonth());

        // category -> (sum of amounts, number of expenses) in a single pass over the list
        Map<CategoryKey, CategoryTotals> totalsByCategory = expenses.stream().collect(
                Collectors.groupingBy(
                        e -> new CategoryKey(e.getCategory().getId(), e.getCategory().getName()),
                        LinkedHashMap::new,
                        Collectors.teeing(
                                Collectors.mapping(Expense::getAmount,
                                        Collectors.reducing(BigDecimal.ZERO, BigDecimal::add)),
                                Collectors.counting(),
                                (sum, n) -> new CategoryTotals(sum, n))));

        List<Budget> budgets = budgetRepository.findAllForUserMonth(userId, ym.getYear(), ym.getMonthValue());
        Map<Long, Budget> budgetByCategoryId = budgets.stream().collect(
                Collectors.toMap(b -> b.getCategory().getId(), Function.identity(), (a, b) -> a));

        // budgeted categories without any spending still appear (with zero total)
        for (Budget b : budgets) {
            totalsByCategory.putIfAbsent(
                    new CategoryKey(b.getCategory().getId(), b.getCategory().getName()),
                    new CategoryTotals(BigDecimal.ZERO, 0L));
        }

        List<CategorySummary> byCategory = totalsByCategory.entrySet().stream()
                .map(entry -> summarize(entry.getKey(), entry.getValue(), budgetByCategoryId.get(entry.getKey().id())))
                .sorted(Comparator.comparing(CategorySummary::total).reversed()
                        .thenComparing(CategorySummary::categoryName))
                .toList();

        BigDecimal total = expenses.stream()
                .map(Expense::getAmount)
                .reduce(BigDecimal.ZERO, BigDecimal::add)
                .setScale(2, RoundingMode.HALF_UP);
        return new MonthlyReport(ym.getYear(), ym.getMonthValue(), total, expenses.size(), byCategory);
    }

    /**
     * Builds the report for one year: total and a total for each of the 12 months (0.00 when empty).
     *
     * @param year calendar year, defaults to the current one
     * @throws BadRequestException if the year is invalid
     */
    @Transactional(readOnly = true)
    public YearlyReport yearly(Long userId, Integer year) {
        int y = year != null ? year : LocalDate.now().getYear();
        LocalDate from;
        LocalDate to;
        try {
            from = LocalDate.of(y, 1, 1);
            to = LocalDate.of(y, 12, 31);
        } catch (DateTimeException e) {
            throw new BadRequestException("Invalid year");
        }
        List<Expense> expenses = expenseRepository.findAllForUserBetween(userId, from, to);

        Map<Integer, BigDecimal> sumByMonth = expenses.stream().collect(
                Collectors.groupingBy(
                        e -> e.getExpenseDate().getMonthValue(),
                        Collectors.mapping(Expense::getAmount,
                                Collectors.reducing(BigDecimal.ZERO, BigDecimal::add))));

        Map<Integer, BigDecimal> monthlyTotals = new LinkedHashMap<>();
        for (int m = 1; m <= 12; m++) {
            monthlyTotals.put(m, sumByMonth.getOrDefault(m, BigDecimal.ZERO).setScale(2, RoundingMode.HALF_UP));
        }
        BigDecimal total = monthlyTotals.values().stream()
                .reduce(BigDecimal.ZERO, BigDecimal::add)
                .setScale(2, RoundingMode.HALF_UP);
        return new YearlyReport(y, total, monthlyTotals);
    }

    private static CategorySummary summarize(CategoryKey key, CategoryTotals totals, Budget budget) {
        BigDecimal total = totals.total().setScale(2, RoundingMode.HALF_UP);
        if (budget == null) {
            return new CategorySummary(key.id(), key.name(), total, null, null, false, totals.count());
        }
        BigDecimal limit = budget.getLimitAmount().setScale(2, RoundingMode.HALF_UP);
        return new CategorySummary(key.id(), key.name(), total, limit, limit.subtract(total),
                total.compareTo(limit) > 0, totals.count());
    }

    private static YearMonth resolveMonth(Integer year, Integer month) {
        YearMonth now = YearMonth.now();
        try {
            return YearMonth.of(year != null ? year : now.getYear(), month != null ? month : now.getMonthValue());
        } catch (DateTimeException e) {
            throw new BadRequestException("Invalid year/month");
        }
    }
}
