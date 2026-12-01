package com.example.propertyauction.auth.service;

import java.nio.charset.StandardCharsets;
import java.util.Optional;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;

import com.example.propertyauction.auth.persistence.AppUser;
import com.example.propertyauction.auth.persistence.AppUserMapper;
import com.example.propertyauction.common.web.ApiException;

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

    public void register(String username, String password, String requestRole) {
        if (password.getBytes(StandardCharsets.UTF_8).length > 72) {
            throw ApiException.invalid("password", "密码最多 72 个 UTF-8 字节");
        }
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
}
