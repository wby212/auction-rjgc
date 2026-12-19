package com.example.propertyauction.auth.web;

import java.util.Map;

import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import com.example.propertyauction.auth.session.SessionAccessException;

@RestControllerAdvice
public class SessionAccessExceptionHandler {

    @ExceptionHandler (SessionAccessException.class)
        public ResponseEntity<Map<String,?>> handlerSessionException(SessionAccessException ex){

        Map<String,?> body = Map.of(
            "code", ex.getCode(),    
            "message", ex.getMessage(),
            "status", ex.getStatus().value()
        ); 

        // 显式指定 JSON：即使请求的 Accept 是 text/event-stream（订阅场次事件），也能正常返回 401/403，而不是 500。
        return ResponseEntity.status(ex.getStatus()).contentType(MediaType.APPLICATION_JSON).body(body);
    }
}
