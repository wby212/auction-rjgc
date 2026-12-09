package com.example.propertyauction.auth.persistence;

import java.time.LocalDateTime;

public record AppUser(Long id, String username, String passwordHash, String role,
                      int failedLoginAttempts, LocalDateTime loginLockedUntil) {

}
