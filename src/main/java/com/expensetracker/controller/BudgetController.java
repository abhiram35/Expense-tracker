package com.expensetracker.controller;

import com.expensetracker.dto.BudgetRequest;
import com.expensetracker.dto.BudgetResponse;
import com.expensetracker.security.AppUserPrincipal;
import com.expensetracker.service.BudgetService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** Budget endpoints (monthly limit per category). */
@RestController
@RequestMapping("/api/budgets")
@Validated
public class BudgetController {

    private final BudgetService budgetService;

    public BudgetController(BudgetService budgetService) {
        this.budgetService = budgetService;
    }

    /** POST /api/budgets - upsert by (user, category, year, month); always 200. */
    @PostMapping
    public BudgetResponse upsert(@AuthenticationPrincipal AppUserPrincipal principal,
                                 @Valid @RequestBody BudgetRequest request) {
        return budgetService.upsert(principal.getId(), request);
    }

    /** GET /api/budgets?year=&month= - budgets of a month (default: current). */
    @GetMapping
    public List<BudgetResponse> list(
            @AuthenticationPrincipal AppUserPrincipal principal,
            @RequestParam(name = "year", required = false) @Min(2000) @Max(2100) Integer year,
            @RequestParam(name = "month", required = false) @Min(1) @Max(12) Integer month) {
        return budgetService.list(principal.getId(), year, month);
    }

    /** DELETE /api/budgets/{id} - 204 on success. */
    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@AuthenticationPrincipal AppUserPrincipal principal, @PathVariable Long id) {
        budgetService.delete(principal.getId(), id);
        return ResponseEntity.noContent().build();
    }
}
