package com.expensetracker.dto.auth;

import com.expensetracker.entity.User;
import java.time.Instant;

/** Public view of a user - never includes the password hash or lockout state. */
public record UserResponse(Long id, String username, String email, String role, Instant createdAt) {

    public static UserResponse from(User user) {
        return new UserResponse(
                user.getId(),
                user.getUsername(),
                user.getEmail(),
                user.getRole() == null ? null : user.getRole().name(),
                user.getCreatedAt());
    }
}
