package com.example.propertyauction.auth.session;

import org.springframework.http.HttpStatus;

public class SessionAccessException extends RuntimeException{

    private final HttpStatus status;
    private final String code;
    public SessionAccessException(HttpStatus status,String code, String message){
        super(message);
        this.status = status;
        this.code = code;
    }

    public HttpStatus getStatus() {
        return status;
    }

    public String getCode(){
        return code;
    }
}
