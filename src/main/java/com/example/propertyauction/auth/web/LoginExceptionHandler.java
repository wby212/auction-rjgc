package com.example.propertyauction.auth.web;

import org.springframework.http.ResponseEntity;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.http.converter.HttpMessageNotReadableException;
import tools.jackson.databind.exc.MismatchedInputException;
import java.util.Map;
//全局异常处理器，专门处理登录接口的参数校验错误
@RestControllerAdvice (assignableTypes = LoginController.class)//专门捕捉LoginController里面的异常
public class LoginExceptionHandler {

    @ExceptionHandler (MethodArgumentNotValidException.class)
    public ResponseEntity<Map<String,String>> handlerValidationException(MethodArgumentNotValidException ex){

        FieldError fieldError = ex.getBindingResult().getFieldError();//getBindingResult获取错误数据，getFieldErrod获取其中一个字段的错误信息
        String field = fieldError.getField();//获取错误字段
        String message = fieldError.getDefaultMessage();//获取自己写的错误信息

        Map<String, String> body = Map.of(
            "code", "INVALID_ARGUMENT",    
            "message", message,
            "field", field
        ); 

        return ResponseEntity.badRequest().body(body);
    }

    @ExceptionHandler (HttpMessageNotReadableException.class) //Spring 使用 Jackson 转换 JSON 时失败，就会抛出 HttpMessageNotReadableException。
    public ResponseEntity<Map<String,String>> handleInvalidJson(HttpMessageNotReadableException ex){    // 默认按照 JSON 格式错误处理
    String field = "body";
    String message = "请求体不是有效的 JSON";

    if(ex.getCause() instanceof MismatchedInputException mismatch 
            && !mismatch.getPath().isEmpty()){
                String propertyName = mismatch.getPath().getFirst().getPropertyName();
                if("username".equals(propertyName) || "password".equals(propertyName)){
                    field = propertyName;
                    message = "必须是字符串";
                }
            }

    // 创建错误响应
    Map<String, String> body = Map.of(
            "code", "INVALID_ARGUMENT",
            "message", message,
            "field", field
    );

    return ResponseEntity.badRequest().body(body);
    }
}
