package com.example.propertyauction.common.web;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.transaction.TransactionException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import tools.jackson.databind.exc.MismatchedInputException;

@RestControllerAdvice
public class ApiExceptionHandler {
    private static final Logger logger = LoggerFactory.getLogger(ApiExceptionHandler.class);

    @ExceptionHandler(ApiException.class)
    public ResponseEntity<Map<String, Object>> businessError(ApiException exception) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("code", exception.code());
        body.put("message", exception.getMessage());
        body.putAll(exception.details());
        // 显式指定 JSON：订阅场次事件的请求 Accept 为 text/event-stream，出错时仍要返回原本的状态码。
        return ResponseEntity.status(exception.status()).contentType(MediaType.APPLICATION_JSON).body(body);
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<Map<String, Object>> invalidField(MethodArgumentNotValidException exception) {
        var fieldError = exception.getBindingResult().getFieldError();
        if (fieldError == null) {
            return businessError(ApiException.invalid("body", "请求参数不合法"));
        }
        String message = fieldError.getDefaultMessage();
        return businessError(ApiException.invalid(fieldError.getField(), message == null ? "字段不合法" : message));
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<Map<String, Object>> unreadableBody(HttpMessageNotReadableException exception) {
        if (exception.getCause() instanceof MismatchedInputException mismatch && !mismatch.getPath().isEmpty()) {
            String field = mismatch.getPath().getFirst().getPropertyName();
            if (field != null) {
                return businessError(ApiException.invalid(field, typeMessage(mismatch.getTargetType())));
            }
        }
        return businessError(ApiException.invalid("body", "请求体不是有效的 JSON 对象"));
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ResponseEntity<Map<String, Object>> invalidId(MethodArgumentTypeMismatchException exception) {
        return businessError(ApiException.invalid(exception.getName(), "ID 必须为正整数"));
    }

    @ExceptionHandler({DataAccessException.class, TransactionException.class})
    public ResponseEntity<Map<String, Object>> databaseError(RuntimeException exception) {
        logger.error("Database operation failed", exception);
        return businessError(new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL_ERROR", "服务器内部错误"));
    }

    private static String typeMessage(Class<?> type) {
        if (type == String.class) {
            return "必须是字符串";
        }
        if (type == Long.class) {
            return "必须是有效范围内的整数";
        }
        if (type == BigDecimal.class) {
            return "必须是数字";
        }
        return "字段类型不合法";
    }
}
