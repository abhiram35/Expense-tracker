package com.expensetracker.service;

import com.expensetracker.dto.ExpenseRequest;
import com.expensetracker.dto.ExpenseResponse;
import com.expensetracker.dto.PageResponse;
import com.expensetracker.entity.Budget;
import com.expensetracker.entity.Category;
import com.expensetracker.entity.Expense;
import com.expensetracker.exception.BadRequestException;
import com.expensetracker.exception.ResourceNotFoundException;
import com.expensetracker.repository.BudgetRepository;
import com.expensetracker.repository.CategoryRepository;
import com.expensetracker.repository.ExpenseRepository;
import com.expensetracker.repository.UserRepository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.Optional;

/**
 * Expense CRUD and listing. Every lookup is scoped by the owner's user id, so another
 * user's expense is indistinguishable from a missing one (404, never 403) which prevents IDOR.
 */
@Service
public class ExpenseService {

    /** Hard upper bound for the page size, regardless of what the client asks for. */
    static final int MAX_PAGE_SIZE = 100;

    private static final Sort DEFAULT_SORT =
            Sort.by(Sort.Direction.DESC, "expenseDate").and(Sort.by(Sort.Direction.DESC, "id"));

    private final ExpenseRepository expenseRepository;
    private final CategoryRepository categoryRepository;
    private final BudgetRepository budgetRepository;
    private final UserRepository userRepository;

    public ExpenseService(ExpenseRepository expenseRepository,
                          CategoryRepository categoryRepository,
                          BudgetRepository budgetRepository,
                          UserRepository userRepository) {
        this.expenseRepository = expenseRepository;
        this.categoryRepository = categoryRepository;
        this.budgetRepository = budgetRepository;
        this.userRepository = userRepository;
    }

    /**
     * Creates an expense for the given user.
     *
     * @param userId  owner id (from the JWT principal)
     * @param request validated request
     * @return the stored expense, with a budgetWarning if the category is now over budget
     * @throws ResourceNotFoundException if the category does not exist
     */
    @Transactional
    public ExpenseResponse create(Long userId, ExpenseRequest request) {
        Category category = findCategory(request.categoryId());
        Expense expense = new Expense();
        expense.setUser(userRepository.getReferenceById(userId));
        apply(expense, request, category);
        Expense saved = expenseRepository.save(expense);
        return toResponse(saved, budgetWarning(userId, saved));
    }

    /**
     * Returns one expense owned by the user.
     *
     * @throws ResourceNotFoundException if it does not exist or belongs to someone else
     */
    @Transactional(readOnly = true)
    public ExpenseResponse get(Long userId, Long id) {
        return toResponse(findOwned(userId, id), null);
    }

    /**
     * Replaces the mutable fields of an owned expense.
     *
     * @throws ResourceNotFoundException if the expense is not owned by the user or the category is unknown
     */
    @Transactional
    public ExpenseResponse update(Long userId, Long id, ExpenseRequest request) {
        Expense expense = findOwned(userId, id);
        Category category = findCategory(request.categoryId());
        apply(expense, request, category);
        Expense saved = expenseRepository.save(expense);
        return toResponse(saved, budgetWarning(userId, saved));
    }

    /**
     * Deletes an owned expense.
     *
     * @throws ResourceNotFoundException if it does not exist or belongs to someone else
     */
    @Transactional
    public void delete(Long userId, Long id) {
        expenseRepository.delete(findOwned(userId, id));
    }

    /**
     * Lists the user's expenses in a date range, newest first (expenseDate desc, id desc).
     *
     * @param from       inclusive start, defaults to the first day of the current month
     * @param to         inclusive end, defaults to the last day of the current month
     * @param categoryId optional category filter
     * @param page       zero-based page index (negative values are treated as 0)
     * @param size       page size, clamped to 1..{@value #MAX_PAGE_SIZE}
     * @throws BadRequestException       if from is after to
     * @throws ResourceNotFoundException if categoryId is given but does not exist
     */
    @Transactional(readOnly = true)
    public PageResponse<ExpenseResponse> list(Long userId, LocalDate from, LocalDate to,
                                              Long categoryId, int page, int size) {
        YearMonth current = YearMonth.now();
        LocalDate start = from != null ? from : current.atDay(1);
        LocalDate end = to != null ? to : current.atEndOfMonth();
        if (start.isAfter(end)) {
            throw new BadRequestException("'from' must not be after 'to'");
        }
        Pageable pageable = PageRequest.of(Math.max(page, 0),
                Math.min(Math.max(size, 1), MAX_PAGE_SIZE), DEFAULT_SORT);

        Page<Expense> result;
        if (categoryId == null) {
            result = expenseRepository.findByUserIdAndExpenseDateBetween(userId, start, end, pageable);
        } else {
            if (!categoryRepository.existsById(categoryId)) {
                throw new ResourceNotFoundException("Category " + categoryId + " not found");
            }
            result = expenseRepository.findByUserIdAndCategoryIdAndExpenseDateBetween(
                    userId, categoryId, start, end, pageable);
        }
        return PageResponse.from(result.map(e -> toResponse(e, null)));
    }

    // ---- helpers ----

    private Expense findOwned(Long userId, Long id) {
        return expenseRepository.findByIdAndUserId(id, userId)
                .orElseThrow(() -> new ResourceNotFoundException("Expense " + id + " not found"));
    }

    private Category findCategory(Long categoryId) {
        return categoryRepository.findById(categoryId)
                .orElseThrow(() -> new ResourceNotFoundException("Category " + categoryId + " not found"));
    }

    private static void apply(Expense expense, ExpenseRequest request, Category category) {
        expense.setCategory(category);
        expense.setAmount(request.amount().setScale(2, RoundingMode.HALF_UP));
        String description = request.description() == null ? null : request.description().strip();
        expense.setDescription(description == null || description.isEmpty() ? null : description);
        expense.setExpenseDate(request.expenseDate());
    }

    /**
     * Returns a warning text when the expense's category is over its budget for the expense's
     * month (the just-saved expense is already included in the sum), otherwise null.
     */
    private String budgetWarning(Long userId, Expense expense) {
        YearMonth month = YearMonth.from(expense.getExpenseDate());
        Long categoryId = expense.getCategory().getId();
        Optional<Budget> budget = budgetRepository.findByUserIdAndCategoryIdAndBudgetYearAndBudgetMonth(
                userId, categoryId, month.getYear(), month.getMonthValue());
        if (budget.isEmpty()) {
            return null;
        }
        BigDecimal limit = budget.get().getLimitAmount().setScale(2, RoundingMode.HALF_UP);
        BigDecimal spent = expenseRepository
                .sumForUserCategoryBetween(userId, categoryId, month.atDay(1), month.atEndOfMonth())
                .setScale(2, RoundingMode.HALF_UP);
        if (spent.compareTo(limit) <= 0) {
            return null;
        }
        return "Budget exceeded for " + expense.getCategory().getName() + " in " + month
                + ": spent " + spent + " of " + limit;
    }

    private static ExpenseResponse toResponse(Expense e, String budgetWarning) {
        return new ExpenseResponse(e.getId(), e.getAmount(), e.getCategory().getId(),
                e.getCategory().getName(), e.getDescription(), e.getExpenseDate(), budgetWarning);
    }
}
