package com.expensetracker.repository;

import com.expensetracker.entity.Expense;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ExpenseRepository extends JpaRepository<Expense, Long> {

    // Ownership is part of the query: another user's id yields empty (-> 404), never the row (no IDOR).
    @EntityGraph(attributePaths = "category")
    Optional<Expense> findByIdAndUserId(Long id, Long userId);

    // @EntityGraph on a to-one association fetches the category in the same SELECT, so a page of
    // N expenses does not trigger N extra category queries and pagination stays in SQL (LIMIT).
    @EntityGraph(attributePaths = "category")
    Page<Expense> findByUserIdAndExpenseDateBetween(Long userId, LocalDate from, LocalDate to, Pageable p);

    @EntityGraph(attributePaths = "category")
    Page<Expense> findByUserIdAndCategoryIdAndExpenseDateBetween(Long userId, Long categoryId,
                                                                 LocalDate from, LocalDate to, Pageable p);

    @Query("SELECT e FROM Expense e JOIN FETCH e.category "
            + "WHERE e.user.id = :userId AND e.expenseDate BETWEEN :fromDate AND :toDate "
            + "ORDER BY e.expenseDate ASC, e.id ASC")
    List<Expense> findAllForUserBetween(@Param("userId") Long userId,
                                        @Param("fromDate") LocalDate from,
                                        @Param("toDate") LocalDate to);

    @Query("SELECT COALESCE(SUM(e.amount), 0) FROM Expense e "
            + "WHERE e.user.id = :userId AND e.category.id = :categoryId "
            + "AND e.expenseDate BETWEEN :fromDate AND :toDate")
    BigDecimal sumForUserCategoryBetween(@Param("userId") Long userId,
                                         @Param("categoryId") Long categoryId,
                                         @Param("fromDate") LocalDate from,
                                         @Param("toDate") LocalDate to);
}
