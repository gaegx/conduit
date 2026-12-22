package com.diploma.platform.platformapi.auth;

import org.springframework.http.HttpStatus;

class AuthRejectedException extends RuntimeException {

    private final int status;
    private final String code;

    AuthRejectedException(int status, String code, String message) {
        super(message);
        this.status = status;
        this.code = code;
    }

    AuthRejectedException(HttpStatus status, String code, String message) {
        this(status.value(), code, message);
    }

    int status() {
        return status;
    }

    String code() {
        return code;
    }
}
