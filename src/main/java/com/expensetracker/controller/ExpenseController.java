package com.expensetracker.controller;

import com.expensetracker.dto.ExpenseRequest;
import com.expensetracker.dto.ExpenseResponse;
import com.expensetracker.dto.PageResponse;
import com.expensetracker.security.AppUserPrincipal;
import com.expensetracker.service.ExpenseService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;
import java.time.LocalDate;

/** Expense endpoints; the user id always comes from the authenticated principal, never from the request. */
@RestController
@RequestMapping("/api/expenses")
@Validated
public class ExpenseController {

    private final ExpenseService expenseService;

    public ExpenseController(ExpenseService expenseService) {
        this.expenseService = expenseService;
    }

    /** POST /api/expenses - creates an expense, 201 with Location header. */
    @PostMapping
    public ResponseEntity<ExpenseResponse> create(@AuthenticationPrincipal AppUserPrincipal principal,
                                                  @Valid @RequestBody ExpenseRequest request) {
        ExpenseResponse created = expenseService.create(principal.getId(), request);
        return ResponseEntity.created(URI.create("/api/expenses/" + created.id())).body(created);
    }

    /** GET /api/expenses/{id} - one expense (404 if missing or not yours). */
    @GetMapping("/{id}")
    public ExpenseResponse get(@AuthenticationPrincipal AppUserPrincipal principal, @PathVariable Long id) {
        return expenseService.get(principal.getId(), id);
    }

    /** PUT /api/expenses/{id} - replaces an expense. */
    @PutMapping("/{id}")
    public ExpenseResponse update(@AuthenticationPrincipal AppUserPrincipal principal,
                                  @PathVariable Long id,
                                  @Valid @RequestBody ExpenseRequest request) {
        return expenseService.update(principal.getId(), id, request);
    }

    /** DELETE /api/expenses/{id} - 204 on success. */
    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@AuthenticationPrincipal AppUserPrincipal principal, @PathVariable Long id) {
        expenseService.delete(principal.getId(), id);
        return ResponseEntity.noContent().build();
    }

    /** GET /api/expenses - paginated list filtered by date range and optional category. */
    @GetMapping
    public PageResponse<ExpenseResponse> list(
            @AuthenticationPrincipal AppUserPrincipal principal,
            @RequestParam(name = "from", required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(name = "to", required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(name = "categoryId", required = false) Long categoryId,
            @RequestParam(name = "page", defaultValue = "0") @Min(0) int page,
            @RequestParam(name = "size", defaultValue = "20") @Min(1) int size) {
        return expenseService.list(principal.getId(), from, to, categoryId, page, size);
    }
}
