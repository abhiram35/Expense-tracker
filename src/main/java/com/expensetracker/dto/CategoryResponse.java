package com.expensetracker.dto;

/** Category as returned by the API. */
public record CategoryResponse(Long id, String name, String description) {
}
