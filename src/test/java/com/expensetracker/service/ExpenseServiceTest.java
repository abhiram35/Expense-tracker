package com.expensetracker.service;

import com.expensetracker.dto.ExpenseRequest;
import com.expensetracker.dto.ExpenseResponse;
import com.expensetracker.dto.PageResponse;
import com.expensetracker.entity.Budget;
import com.expensetracker.entity.Category;
import com.expensetracker.entity.Expense;
import com.expensetracker.entity.User;
import com.expensetracker.exception.BadRequestException;
import com.expensetracker.exception.ResourceNotFoundException;
import com.expensetracker.repository.BudgetRepository;
import com.expensetracker.repository.CategoryRepository;
import com.expensetracker.repository.ExpenseRepository;
import com.expensetracker.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ExpenseServiceTest {

    private static final Long USER_ID = 1L;
    private static final Long OTHER_USER_ID = 2L;
    private static final Long CATEGORY_ID = 3L;
    private static final LocalDate NOV_15 = LocalDate.of(2026, 11, 15);

    @Mock private ExpenseRepository expenseRepository;
    @Mock private CategoryRepository categoryRepository;
    @Mock private BudgetRepository budgetRepository;
    @Mock private UserRepository userRepository;

    private ExpenseService service;

    @BeforeEach
    void setUp() {
        service = new ExpenseService(expenseRepository, categoryRepository, budgetRepository, userRepository);
    }

    // ---- budget warning ----

    @Test
    void create_setsBudgetWarning_whenCategoryExceedsBudget() {
        stubSuccessfulCreate();
        when(budgetRepository.findByUserIdAndCategoryIdAndBudgetYearAndBudgetMonth(USER_ID, CATEGORY_ID, 2026, 11))
                .thenReturn(Optional.of(budget("100.00")));
        when(expenseRepository.sumForUserCategoryBetween(
                USER_ID, CATEGORY_ID, LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 30)))
                .thenReturn(new BigDecimal("120.00"));

        ExpenseResponse response = service.create(USER_ID, request("25.00"));

        assertNotNull(response.budgetWarning());
        assertEquals(100L, response.id());
        assertEquals("Food", response.categoryName());
    }

    @Test
    void create_hasNoWarning_whenSpendingEqualsBudget() {
        stubSuccessfulCreate();
        when(budgetRepository.findByUserIdAndCategoryIdAndBudgetYearAndBudgetMonth(USER_ID, CATEGORY_ID, 2026, 11))
                .thenReturn(Optional.of(budget("100.00")));
        when(expenseRepository.sumForUserCategoryBetween(
                USER_ID, CATEGORY_ID, LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 30)))
                .thenReturn(new BigDecimal("100.00"));

        assertNull(service.create(USER_ID, request("25.00")).budgetWarning());
    }

    @Test
    void create_hasNoWarning_andSkipsSum_whenNoBudgetDefined() {
        stubSuccessfulCreate();
        when(budgetRepository.findByUserIdAndCategoryIdAndBudgetYearAndBudgetMonth(USER_ID, CATEGORY_ID, 2026, 11))
                .thenReturn(Optional.empty());

        assertNull(service.create(USER_ID, request("25.00")).budgetWarning());
        verify(expenseRepository, never()).sumForUserCategoryBetween(any(), any(), any(), any());
    }

    @Test
    void create_normalisesAmountToScaleTwo() {
        stubSuccessfulCreate();
        when(budgetRepository.findByUserIdAndCategoryIdAndBudgetYearAndBudgetMonth(USER_ID, CATEGORY_ID, 2026, 11))
                .thenReturn(Optional.empty());

        ExpenseResponse response = service.create(USER_ID, request("10.5"));

        assertEquals(new BigDecimal("10.50"), response.amount());
    }

    @Test
    void create_throwsNotFound_whenCategoryMissing() {
        when(categoryRepository.findById(CATEGORY_ID)).thenReturn(Optional.empty());

        assertThrows(ResourceNotFoundException.class, () -> service.create(USER_ID, request("5.00")));
        verify(expenseRepository, never()).save(any());
    }

    // ---- IDOR: every lookup is scoped by user id ----

    @Test
    void get_otherUsersExpense_throwsNotFound() {
        when(expenseRepository.findByIdAndUserId(7L, OTHER_USER_ID)).thenReturn(Optional.empty());

        assertThrows(ResourceNotFoundException.class, () -> service.get(OTHER_USER_ID, 7L));
    }

    @Test
    void update_otherUsersExpense_throwsNotFound_andNeverSaves() {
        when(expenseRepository.findByIdAndUserId(7L, OTHER_USER_ID)).thenReturn(Optional.empty());

        assertThrows(ResourceNotFoundException.class,
                () -> service.update(OTHER_USER_ID, 7L, request("5.00")));
        verify(expenseRepository, never()).save(any());
        verifyNoInteractions(categoryRepository);
    }

    @Test
    void delete_otherUsersExpense_throwsNotFound_andNeverDeletes() {
        when(expenseRepository.findByIdAndUserId(7L, OTHER_USER_ID)).thenReturn(Optional.empty());

        assertThrows(ResourceNotFoundException.class, () -> service.delete(OTHER_USER_ID, 7L));
        verify(expenseRepository, never()).delete(any(Expense.class));
    }

    @Test
    void delete_ownExpense_deletesIt() {
        Expense expense = expense(7L, "5.00");
        when(expenseRepository.findByIdAndUserId(7L, USER_ID)).thenReturn(Optional.of(expense));

        service.delete(USER_ID, 7L);

        verify(expenseRepository).delete(expense);
    }

    // ---- listing ----

    @Test
    void list_fromAfterTo_throwsBadRequest() {
        assertThrows(BadRequestException.class, () -> service.list(
                USER_ID, LocalDate.of(2026, 12, 2), LocalDate.of(2026, 12, 1), null, 0, 20));
        verifyNoInteractions(expenseRepository);
    }

    @Test
    void list_capsPageSizeAt100_andSortsNewestFirst() {
        LocalDate from = LocalDate.of(2026, 11, 1);
        LocalDate to = LocalDate.of(2026, 11, 30);
        when(expenseRepository.findByUserIdAndExpenseDateBetween(eq(USER_ID), eq(from), eq(to), any(Pageable.class)))
                .thenAnswer(inv -> new PageImpl<Expense>(List.of(expense(1L, "5.00")), inv.getArgument(3), 1));

        PageResponse<ExpenseResponse> page = service.list(USER_ID, from, to, null, 0, 500);

        ArgumentCaptor<Pageable> captor = ArgumentCaptor.forClass(Pageable.class);
        verify(expenseRepository).findByUserIdAndExpenseDateBetween(eq(USER_ID), eq(from), eq(to), captor.capture());
        Pageable pageable = captor.getValue();
        assertEquals(100, pageable.getPageSize());
        assertEquals(Sort.Direction.DESC, pageable.getSort().getOrderFor("expenseDate").getDirection());
        assertEquals(Sort.Direction.DESC, pageable.getSort().getOrderFor("id").getDirection());
        assertEquals(100, page.size());
        assertEquals(1, page.content().size());
    }

    @Test
    void list_defaultsToCurrentMonth() {
        YearMonth now = YearMonth.now();
        when(expenseRepository.findByUserIdAndExpenseDateBetween(
                eq(USER_ID), eq(now.atDay(1)), eq(now.atEndOfMonth()), any(Pageable.class)))
                .thenAnswer(inv -> new PageImpl<Expense>(List.of(), inv.getArgument(3), 0));

        PageResponse<ExpenseResponse> page = service.list(USER_ID, null, null, null, 0, 20);

        assertEquals(0, page.totalElements());
    }

    @Test
    void list_withCategoryFilter_usesCategoryQuery() {
        LocalDate from = LocalDate.of(2026, 11, 1);
        LocalDate to = LocalDate.of(2026, 11, 30);
        when(categoryRepository.existsById(CATEGORY_ID)).thenReturn(true);
        when(expenseRepository.findByUserIdAndCategoryIdAndExpenseDateBetween(
                eq(USER_ID), eq(CATEGORY_ID), eq(from), eq(to), any(Pageable.class)))
                .thenAnswer(inv -> new PageImpl<Expense>(List.of(expense(1L, "5.00")), inv.getArgument(4), 1));

        PageResponse<ExpenseResponse> page = service.list(USER_ID, from, to, CATEGORY_ID, 0, 20);

        assertEquals(1, page.content().size());
        verify(expenseRepository, never()).findByUserIdAndExpenseDateBetween(any(), any(), any(), any());
    }

    @Test
    void list_withUnknownCategory_throwsNotFound() {
        when(categoryRepository.existsById(99L)).thenReturn(false);

        assertThrows(ResourceNotFoundException.class, () -> service.list(
                USER_ID, LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 30), 99L, 0, 20));
    }

    // ---- fixtures ----

    private void stubSuccessfulCreate() {
        when(categoryRepository.findById(CATEGORY_ID)).thenReturn(Optional.of(category()));
        when(userRepository.getReferenceById(USER_ID)).thenReturn(user());
        when(expenseRepository.save(any(Expense.class))).thenAnswer(inv -> {
            Expense e = inv.getArgument(0);
            e.setId(100L);
            return e;
        });
    }

    private static ExpenseRequest request(String amount) {
        return new ExpenseRequest(new BigDecimal(amount), CATEGORY_ID, "  lunch ", NOV_15);
    }

    private static User user() {
        User u = new User();
        u.setId(USER_ID);
        return u;
    }

    private static Category category() {
        Category c = new Category();
        c.setId(CATEGORY_ID);
        c.setName("Food");
        return c;
    }

    private static Budget budget(String limit) {
        Budget b = new Budget();
        b.setId(50L);
        b.setUser(user());
        b.setCategory(category());
        b.setBudgetYear(2026);
        b.setBudgetMonth(11);
        b.setLimitAmount(new BigDecimal(limit));
        return b;
    }

    private static Expense expense(Long id, String amount) {
        Expense e = new Expense();
        e.setId(id);
        e.setUser(user());
        e.setCategory(category());
        e.setAmount(new BigDecimal(amount));
        e.setExpenseDate(NOV_15);
        return e;
    }
}
