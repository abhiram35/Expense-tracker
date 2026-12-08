package com.expensetracker.dto.auth;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record RegisterRequest(
        @NotBlank
        @Size(min = 3, max = 50)
        @Pattern(regexp = "^[a-zA-Z0-9_]+$", message = "may contain only letters, digits and underscore")
        String username,

        @NotBlank
        @Email
        @Size(max = 100)
        String email,

        // BCrypt only uses the first 72 bytes of input, hence the upper bound.
        @NotBlank
        @Size(min = 8, max = 72)
        @Pattern(regexp = "^(?=.*[a-z])(?=.*[A-Z])(?=.*\\d).+$",
                message = "must contain at least one uppercase letter, one lowercase letter and one digit")
        String password
) {
    /** Never log the password. */
    @Override
    public String toString() {
        return "RegisterRequest{username='" + username + "', email='" + email + "', password=***}";
    }
}
