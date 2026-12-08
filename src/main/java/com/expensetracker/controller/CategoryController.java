package com.expensetracker.controller;

import com.expensetracker.dto.CategoryResponse;
import com.expensetracker.service.CategoryService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** Read-only category list. */
@RestController
@RequestMapping("/api/categories")
public class CategoryController {

    private final CategoryService categoryService;

    public CategoryController(CategoryService categoryService) {
        this.categoryService = categoryService;
    }

    /** GET /api/categories - all categories ordered by name. */
    @GetMapping
    public List<CategoryResponse> list() {
        return categoryService.findAll();
    }
}
