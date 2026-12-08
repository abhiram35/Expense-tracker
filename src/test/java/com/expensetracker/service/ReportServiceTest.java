package com.expensetracker.service;

import com.expensetracker.dto.CategorySummary;
import com.expensetracker.dto.MonthlyReport;
import com.expensetracker.dto.YearlyReport;
import com.expensetracker.entity.Budget;
import com.expensetracker.entity.Category;
import com.expensetracker.entity.Expense;
import com.expensetracker.exception.BadRequestException;
import com.expensetracker.repository.BudgetRepository;
import com.expensetracker.repository.ExpenseRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ReportServiceTest {

    private static final Long USER_ID = 1L;

    private static final Category FOOD = category(10L, "Food");
    private static final Category TRANSPORT = category(11L, "Transport");
    private static final Category RENT = category(12L, "Rent");

    @Mock private ExpenseRepository expenseRepository;
    @Mock private BudgetRepository budgetRepository;

    private ReportService service;

    @BeforeEach
    void setUp() {
        service = new ReportService(expenseRepository, budgetRepository);
    }

    @Test
    void monthly_groupsTotalsAndCountsByCategory_sortedByTotalDesc() {
        stubMonth(List.of(
                        expense(FOOD, "10.50", 2026, 11, 3),
                        expense(TRANSPORT, "5.00", 2026, 11, 4),
                        expense(FOOD, "20.25", 2026, 11, 20)),
                List.of());

        MonthlyReport report = service.monthly(USER_ID, 2026, 11);

        assertEquals(2026, report.year());
        assertEquals(11, report.month());
        assertEquals(new BigDecimal("35.75"), report.total());
        assertEquals(3, report.expenseCount());
        assertEquals(2, report.byCategory().size());

        CategorySummary first = report.byCategory().get(0);
        assertEquals("Food", first.categoryName());
        assertEquals(new BigDecimal("30.75"), first.total());
        assertEquals(2, first.count());
        assertNull(first.budget());
        assertNull(first.remaining());
        assertFalse(first.exceeded());

        CategorySummary second = report.byCategory().get(1);
        assertEquals("Transport", second.categoryName());
        assertEquals(new BigDecimal("5.00"), second.total());
        assertEquals(1, second.count());
    }

    @Test
    void monthly_flagsExceededBudget_andComputesRemaining() {
        stubMonth(List.of(
                        expense(FOOD, "10.50", 2026, 11, 3),
                        expense(FOOD, "20.25", 2026, 11, 20)),
                List.of(budget(FOOD, "30.00")));

        CategorySummary food = service.monthly(USER_ID, 2026, 11).byCategory().get(0);

        assertEquals(new BigDecimal("30.00"), food.budget());
        assertEquals(new BigDecimal("-0.75"), food.remaining());
        assertTrue(food.exceeded());
    }

    @Test
    void monthly_spendingExactlyAtLimit_isNotExceeded() {
        stubMonth(List.of(expense(FOOD, "30.00", 2026, 11, 3)), List.of(budget(FOOD, "30.00")));

        CategorySummary food = service.monthly(USER_ID, 2026, 11).byCategory().get(0);

        assertEquals(new BigDecimal("0.00"), food.remaining());
        assertFalse(food.exceeded());
    }

    @Test
    void monthly_includesBudgetedCategoryWithoutSpending() {
        stubMonth(List.of(expense(FOOD, "10.00", 2026, 11, 3)), List.of(budget(RENT, "500.00")));

        MonthlyReport report = service.monthly(USER_ID, 2026, 11);

        assertEquals(2, report.byCategory().size());
        CategorySummary rent = report.byCategory().get(1); // zero total sorts last
        assertEquals("Rent", rent.categoryName());
        assertEquals(new BigDecimal("0.00"), rent.total());
        assertEquals(0, rent.count());
        assertEquals(new BigDecimal("500.00"), rent.remaining());
        assertFalse(rent.exceeded());
        assertEquals(1, report.expenseCount());
    }

    @Test
    void monthly_emptyMonth_returnsZeroTotalAndNoCategories() {
        stubMonth(List.of(), List.of());

        MonthlyReport report = service.monthly(USER_ID, 2026, 11);

        assertEquals(new BigDecimal("0.00"), report.total());
        assertEquals(0, report.expenseCount());
        assertTrue(report.byCategory().isEmpty());
    }

    @Test
    void monthly_invalidMonth_throwsBadRequest() {
        assertThrows(BadRequestException.class, () -> service.monthly(USER_ID, 2026, 13));
    }

    @Test
    void yearly_sumsPerMonth_andFillsAllTwelveMonths() {
        when(expenseRepository.findAllForUserBetween(USER_ID, LocalDate.of(2026, 1, 1), LocalDate.of(2026, 12, 31)))
                .thenReturn(List.of(
                        expense(FOOD, "10.50", 2026, 1, 5),
                        expense(TRANSPORT, "4.50", 2026, 1, 25),
                        expense(FOOD, "100.00", 2026, 3, 1)));

        YearlyReport report = service.yearly(USER_ID, 2026);

        assertEquals(2026, report.year());
        assertEquals(12, report.monthlyTotals().size());
        assertEquals(new BigDecimal("15.00"), report.monthlyTotals().get(1));
        assertEquals(new BigDecimal("0.00"), report.monthlyTotals().get(2));
        assertEquals(new BigDecimal("100.00"), report.monthlyTotals().get(3));
        assertEquals(new BigDecimal("0.00"), report.monthlyTotals().get(12));
        assertEquals(new BigDecimal("115.00"), report.total());
    }

    // ---- fixtures ----

    /** Stubbing with exact date arguments also verifies the service computed the right month range. */
    private void stubMonth(List<Expense> expenses, List<Budget> budgets) {
        when(expenseRepository.findAllForUserBetween(USER_ID, LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 30)))
                .thenReturn(expenses);
        when(budgetRepository.findAllForUserMonth(USER_ID, 2026, 11)).thenReturn(budgets);
    }

    private static Category category(Long id, String name) {
        Category c = new Category();
        c.setId(id);
        c.setName(name);
        return c;
    }

    private static Expense expense(Category category, String amount, int year, int month, int day) {
        Expense e = new Expense();
        e.setCategory(category);
        e.setAmount(new BigDecimal(amount));
        e.setExpenseDate(LocalDate.of(year, month, day));
        return e;
    }

    private static Budget budget(Category category, String limit) {
        Budget b = new Budget();
        b.setCategory(category);
        b.setBudgetYear(2026);
        b.setBudgetMonth(11);
        b.setLimitAmount(new BigDecimal(limit));
        return b;
    }
}
