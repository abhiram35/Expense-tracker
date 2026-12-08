package com.expensetracker.controller;

import com.expensetracker.dto.MonthlyReport;
import com.expensetracker.dto.YearlyReport;
import com.expensetracker.security.AppUserPrincipal;
import com.expensetracker.service.ReportService;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Spending reports. */
@RestController
@RequestMapping("/api/reports")
@Validated
public class ReportController {

    private final ReportService reportService;

    public ReportController(ReportService reportService) {
        this.reportService = reportService;
    }

    /** GET /api/reports/monthly?year=&month= - defaults to the current month. */
    @GetMapping("/monthly")
    public MonthlyReport monthly(
            @AuthenticationPrincipal AppUserPrincipal principal,
            @RequestParam(name = "year", required = false) @Min(2000) @Max(2100) Integer year,
            @RequestParam(name = "month", required = false) @Min(1) @Max(12) Integer month) {
        return reportService.monthly(principal.getId(), year, month);
    }

    /** GET /api/reports/yearly?year= - defaults to the current year. */
    @GetMapping("/yearly")
    public YearlyReport yearly(
            @AuthenticationPrincipal AppUserPrincipal principal,
            @RequestParam(name = "year", required = false) @Min(2000) @Max(2100) Integer year) {
        return reportService.yearly(principal.getId(), year);
    }
}
