package com.Shubh.Projects.Prompt2App.errors;

import io.jsonwebtoken.JwtException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.util.List;

@Slf4j // for logging
@RestControllerAdvice
public class GlobalExceptionHandler {

    @ExceptionHandler(ProjectBusyException.class)
    ResponseEntity<ApiError> handleProjectBusyException(ProjectBusyException ex) {
        // Return our error format so the frontend can display the retry message.
        ApiError apiError = new ApiError(ex.getReason(), HttpStatus.CONFLICT);
        return new ResponseEntity<>(apiError, apiError.status());
    }

    // for other exceptions
    @ExceptionHandler(BadRequestException.class)
    ResponseEntity<ApiError> handleBadRequestException(BadRequestException ex) {
        ApiError apiError = new ApiError(ex.getMessage(), HttpStatus.BAD_REQUEST);
        log.error(apiError.toString(), ex);
        return new ResponseEntity<>(apiError, apiError.status());
    }


    @ExceptionHandler(MethodArgumentNotValidException.class)
    ResponseEntity<ApiError> handleInvalidInputException(MethodArgumentNotValidException ex) {
        List<ApiFieldError> errors = ex
                .getBindingResult()
                .getFieldErrors()
                .stream()
                .map(error -> new ApiFieldError(error.getField(), error.getDefaultMessage()))
                .toList();

        ApiError apiError = new ApiError("Input Validation Error", HttpStatus.BAD_REQUEST, errors);
        log.error(apiError.toString(), ex);
        return new ResponseEntity<>(apiError, apiError.status());
    }

    @ExceptionHandler(ResourceNotFoundException.class)
    ResponseEntity<ApiError> handleResourceNotFoundException(ResourceNotFoundException ex) {
        ApiError apiError = new ApiError(ex.getResourceName() + " with id: " + ex.getResourceId() + " not found",
                HttpStatus.NOT_FOUND);
        log.error(apiError.toString(), ex);
        return new ResponseEntity<>(apiError, apiError.status());
    }

    @ExceptionHandler(JwtException.class)
    public ResponseEntity<ApiError> handleJwtException(JwtException ex) {
        ApiError apiError = new ApiError(ex.getMessage(), HttpStatus.UNAUTHORIZED);
        log.error(apiError.toString(), ex);
        return new ResponseEntity<>(apiError, apiError.status());
    }

    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<ApiError> handleAccessDeniedException(AccessDeniedException ex) {
        // Return a consistent error response when the authenticated
        // user does not have permission to access the resource.
        ApiError apiError = new ApiError("Access Denied", HttpStatus.FORBIDDEN);
        log.warn(apiError.toString());
        return new ResponseEntity<>(apiError, apiError.status());
    }
}
