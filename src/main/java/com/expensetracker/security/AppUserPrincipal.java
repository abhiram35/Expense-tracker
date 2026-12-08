package com.expensetracker.security;

import com.expensetracker.entity.Role;
import com.expensetracker.entity.User;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.UserDetails;

/**
 * Immutable security view of a {@link User}. Controllers receive it through
 * {@code @AuthenticationPrincipal AppUserPrincipal principal} and pass {@link #getId()} to services,
 * so every data lookup can be scoped to the authenticated user (IDOR protection).
 */
public class AppUserPrincipal implements UserDetails {

    private static final long serialVersionUID = 1L;

    private final Long id;
    private final String username;
    private final String passwordHash;
    private final Role role;
    private final boolean enabled;
    private final Instant lockedUntil;

    public AppUserPrincipal(Long id, String username, String passwordHash, Role role,
                            boolean enabled, Instant lockedUntil) {
        this.id = id;
        this.username = username;
        this.passwordHash = passwordHash;
        this.role = role == null ? Role.USER : role;
        this.enabled = enabled;
        this.lockedUntil = lockedUntil;
    }

    public static AppUserPrincipal from(User user) {
        return new AppUserPrincipal(
                user.getId(),
                user.getUsername(),
                user.getPasswordHash(),
                user.getRole(),
                user.isEnabled(),
                user.getLockedUntil());
    }

    public Long getId() {
        return id;
    }

    public Role getRole() {
        return role;
    }

    public Instant getLockedUntil() {
        return lockedUntil;
    }

    @Override
    public Collection<? extends GrantedAuthority> getAuthorities() {
        return List.of(new SimpleGrantedAuthority("ROLE_" + role.name()));
    }

    @Override
    public String getPassword() {
        return passwordHash;
    }

    @Override
    public String getUsername() {
        return username;
    }

    @Override
    public boolean isAccountNonExpired() {
        return true;
    }

    /** Locked only while {@code lockedUntil} lies in the future; the lock expires by itself. */
    @Override
    public boolean isAccountNonLocked() {
        return lockedUntil == null || !lockedUntil.isAfter(Instant.now());
    }

    @Override
    public boolean isCredentialsNonExpired() {
        return true;
    }

    @Override
    public boolean isEnabled() {
        return enabled;
    }

    // Never print the password hash.
    @Override
    public String toString() {
        return "AppUserPrincipal{id=" + id + ", username='" + username + "', role=" + role + "}";
    }
}
