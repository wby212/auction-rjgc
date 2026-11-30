package com.example.propertyauction.auth.service;

import java.util.Optional;

import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;

import com.example.propertyauction.auth.persistence.AppUser;
import com.example.propertyauction.auth.persistence.AppUserMapper;

@Service 
public class LoginService {
    
    private final AppUserMapper mapper;
    private final BCryptPasswordEncoder passwordEncoder = new BCryptPasswordEncoder();

    public LoginService(AppUserMapper mapper){
        this.mapper = mapper;
    }
    public Optional<AppUser> authenticate(String username, String password){ //optional表示里面装的值存不存在不确定，避免用null出问题
        AppUser user = mapper.findByUsername(username);
        if (user == null || !passwordEncoder.matches(password, user.passwordHash())) {
            return Optional.empty();
        }

        return Optional.of(user);
    }
}
