package com.example.propertyauction.auth.web;

import java.util.Map;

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

        return ResponseEntity.status(ex.getStatus()).body(body);
    }
}
