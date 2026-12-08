package com.expensetracker.repository;

import com.expensetracker.entity.Budget;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface BudgetRepository extends JpaRepository<Budget, Long> {

    @EntityGraph(attributePaths = "category")
    Optional<Budget> findByIdAndUserId(Long id, Long userId);

    // Uses the unique key (user_id, category_id, budget_year, budget_month) as its index.
    @EntityGraph(attributePaths = "category")
    Optional<Budget> findByUserIdAndCategoryIdAndBudgetYearAndBudgetMonth(Long userId, Long categoryId, int year, int month);

    @Query("SELECT b FROM Budget b JOIN FETCH b.category "
            + "WHERE b.user.id = :userId AND b.budgetYear = :budgetYear AND b.budgetMonth = :budgetMonth "
            + "ORDER BY b.category.name ASC")
    List<Budget> findAllForUserMonth(@Param("userId") Long userId,
                                     @Param("budgetYear") int year,
                                     @Param("budgetMonth") int month);
}
