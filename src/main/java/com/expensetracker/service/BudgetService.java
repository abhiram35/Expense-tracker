package com.expensetracker.service;

import com.expensetracker.dto.BudgetRequest;
import com.expensetracker.dto.BudgetResponse;
import com.expensetracker.entity.Budget;
import com.expensetracker.entity.Category;
import com.expensetracker.exception.BadRequestException;
import com.expensetracker.exception.ResourceNotFoundException;
import com.expensetracker.repository.BudgetRepository;
import com.expensetracker.repository.CategoryRepository;
import com.expensetracker.repository.ExpenseRepository;
import com.expensetracker.repository.UserRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.DateTimeException;
import java.time.YearMonth;
import java.util.Comparator;
import java.util.List;

/** Monthly per-category budgets. All lookups are scoped by user id. */
@Service
public class BudgetService {

    private final BudgetRepository budgetRepository;
    private final CategoryRepository categoryRepository;
    private final ExpenseRepository expenseRepository;
    private final UserRepository userRepository;

    public BudgetService(BudgetRepository budgetRepository,
                         CategoryRepository categoryRepository,
                         ExpenseRepository expenseRepository,
                         UserRepository userRepository) {
        this.budgetRepository = budgetRepository;
        this.categoryRepository = categoryRepository;
        this.expenseRepository = expenseRepository;
        this.userRepository = userRepository;
    }

    /**
     * Creates the budget for (user, category, year, month) or replaces its limit if it exists.
     *
     * @throws ResourceNotFoundException if the category does not exist
     * @throws BadRequestException       if the limit rounds to zero at scale 2
     */
    @Transactional
    public BudgetResponse upsert(Long userId, BudgetRequest request) {
        Category category = categoryRepository.findById(request.categoryId())
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Category " + request.categoryId() + " not found"));
        BigDecimal limit = request.limitAmount().setScale(2, RoundingMode.HALF_UP);
        if (limit.signum() <= 0) {
            throw new BadRequestException("limitAmount must be at least 0.01");
        }
        Budget budget = budgetRepository
                .findByUserIdAndCategoryIdAndBudgetYearAndBudgetMonth(userId, category.getId(), request.year(), request.month())
                .orElseGet(() -> {
                    Budget created = new Budget();
                    created.setUser(userRepository.getReferenceById(userId));
                    created.setCategory(category);
                    created.setBudgetYear(request.year());
                    created.setBudgetMonth(request.month());
                    return created;
                });
        budget.setLimitAmount(limit);
        return toResponse(userId, budgetRepository.save(budget));
    }

    /**
     * Lists the user's budgets for a month (defaults to the current month), sorted by category name.
     *
     * @throws BadRequestException if year/month do not form a valid month
     */
    @Transactional(readOnly = true)
    public List<BudgetResponse> list(Long userId, Integer year, Integer month) {
        YearMonth ym = resolveMonth(year, month);
        return budgetRepository.findAllForUserMonth(userId, ym.getYear(), ym.getMonthValue()).stream()
                .map(b -> toResponse(userId, b))
                .sorted(Comparator.comparing(BudgetResponse::categoryName))
                .toList();
    }

    /**
     * Deletes an owned budget.
     *
     * @throws ResourceNotFoundException if it does not exist or belongs to someone else
     */
    @Transactional
    public void delete(Long userId, Long id) {
        Budget budget = budgetRepository.findByIdAndUserId(id, userId)
                .orElseThrow(() -> new ResourceNotFoundException("Budget " + id + " not found"));
        budgetRepository.delete(budget);
    }

    private BudgetResponse toResponse(Long userId, Budget b) {
        YearMonth ym = YearMonth.of(b.getBudgetYear(), b.getBudgetMonth());
        BigDecimal limit = b.getLimitAmount().setScale(2, RoundingMode.HALF_UP);
        BigDecimal spent = expenseRepository
                .sumForUserCategoryBetween(userId, b.getCategory().getId(), ym.atDay(1), ym.atEndOfMonth())
                .setScale(2, RoundingMode.HALF_UP);
        return new BudgetResponse(b.getId(), b.getCategory().getId(), b.getCategory().getName(),
                b.getBudgetYear(), b.getBudgetMonth(), limit, spent, limit.subtract(spent),
                spent.compareTo(limit) > 0);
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
