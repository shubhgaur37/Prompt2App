package com.Shubh.Projects.Prompt2App.errors;

import com.fasterxml.jackson.annotation.JsonInclude;
import org.springframework.http.HttpStatus;

import java.time.Instant;
import java.util.List;


public record ApiError(String message,
                       HttpStatus status,
                       Instant timestamp,
                       @JsonInclude(JsonInclude.Include.NON_NULL) List<ApiFieldError> errors) {

    ApiError(String message, HttpStatus status) {
        this(message, status, Instant.now(), null);
    }

    ApiError(String message, HttpStatus status, List<ApiFieldError> errors) {
        this(message, status, Instant.now(), errors);
    }


}

record ApiFieldError(String fieldName, String error) {
}
