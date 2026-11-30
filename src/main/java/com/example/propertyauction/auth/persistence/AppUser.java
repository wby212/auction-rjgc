package com.example.propertyauction.auth.persistence;

public record AppUser(Long id, String username, String passwordHash, String role) {

}
