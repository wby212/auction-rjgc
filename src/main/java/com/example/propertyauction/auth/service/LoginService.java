package com.example.propertyauction.auth.service;

import java.nio.charset.StandardCharsets;
import java.time.Duration;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.example.propertyauction.auth.persistence.AppUser;
import com.example.propertyauction.auth.persistence.AppUserMapper;
import com.example.propertyauction.common.persistence.DatabaseClock;
import com.example.propertyauction.common.web.ApiException;

@Service 
public class LoginService {
    private static final int MAX_FAILED_ATTEMPTS = 5;
    private static final Duration LOCK_DURATION = Duration.ofMinutes(10);

    private final AppUserMapper mapper;
    private final DatabaseClock clock;
    private final BCryptPasswordEncoder passwordEncoder = new BCryptPasswordEncoder();

    public LoginService(AppUserMapper mapper, DatabaseClock clock) {
        this.mapper = mapper;
        this.clock = clock;
    }

    @Transactional
    public Authentication authenticate(String username, String password) {
        validatePasswordLength(password);
        AppUser user = mapper.lockByUsername(username);
        if (user == null) {
            return new Authentication(null, 0);
        }

        var lockedUntil = user.loginLockedUntil();
        var now = clock.now();
        if (lockedUntil != null && now.isBefore(lockedUntil)) {
            Duration remaining = Duration.between(now, lockedUntil);
            return new Authentication(null, remaining.toSeconds() + (remaining.getNano() == 0 ? 0 : 1));
        }

        if (passwordEncoder.matches(password, user.passwordHash())) {
            if (user.failedLoginAttempts() != 0 || lockedUntil != null) {
                mapper.updateLoginState(user.id(), 0, null);
            }
            return new Authentication(user, 0);
        }

        int attempts = lockedUntil == null ? user.failedLoginAttempts() + 1 : 1;
        if (attempts >= MAX_FAILED_ATTEMPTS) {
            mapper.updateLoginState(user.id(), MAX_FAILED_ATTEMPTS, clock.now().plus(LOCK_DURATION));
            return new Authentication(null, LOCK_DURATION.toSeconds());
        }
        mapper.updateLoginState(user.id(), attempts, null);
        return new Authentication(null, 0);
    }

    public void register(String username, String password, String requestRole) {
        validatePasswordLength(password);
        String role = requestRole == null ? "BIDDER" : requestRole;
        if (!role.equals("BIDDER") && !role.equals("SELLER")) {
            throw ApiException.invalid("role", "角色必须是买方BIDDER或卖方SELLER");
        }
        String passwordHash = passwordEncoder.encode(password);

        try {
            mapper.addUser(username, passwordHash, role);
        } catch (DuplicateKeyException ex) {
            throw ApiException.conflict("USERNAME_TAKEN", "用户名已被占用");
        }
    }

    private static void validatePasswordLength(String password) {
        if (password.getBytes(StandardCharsets.UTF_8).length > 72) {
            throw ApiException.invalid("password", "密码最多 72 个 UTF-8 字节");
        }
    }

    public record Authentication(AppUser user, long retryAfterSeconds) {
    }
}
