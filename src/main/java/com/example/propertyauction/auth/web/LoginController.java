package com.example.propertyauction.auth.web;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import com.example.propertyauction.auth.persistence.AppUser;
import com.example.propertyauction.auth.service.LoginService;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import jakarta.validation.Valid;

import java.util.Map;

@RestController 
public class LoginController {

    private final LoginService loginService;

    public LoginController(LoginService loginService){
        this.loginService = loginService;
    }
    @PostMapping ("/api/login")
    public ResponseEntity<?> login(@RequestBody  @Valid LoginRequest loginRequest, HttpServletRequest request){ //前端的请求里面有json{"username": xxx,"password": xxx}，@RequestBody会把它转化成LoginRequest类型，@Valid会校验非法值
        
        var authenticate = loginService.authenticate(loginRequest.username(), loginRequest.password());
        if( authenticate.isEmpty()){
            return ResponseEntity.status(401).body(Map.of(
                "code", "INVALID_CREDENTIALS",
                "message", "用户名或密码错误"
            ));
        }

        AppUser user = authenticate.get();
        HttpSession session = request.getSession(false);
        if(session == null){
            session = request.getSession();
        }
        else{
            request.changeSessionId();
        }

        session.setAttribute("userId", user.id());
        session.setAttribute("username", user.username());
        session.setAttribute("role", user.role());
        return ResponseEntity.ok(new LoginResponse(user.id(),user.username(),user.role()));
    }

    @PostMapping("/api/register")
    public ResponseEntity<Void> register(@RequestBody @Valid RegisterRequest request) {
        loginService.register(request.username(), request.password(), request.role());
        return ResponseEntity.status(HttpStatus.CREATED).build();
    }
}
