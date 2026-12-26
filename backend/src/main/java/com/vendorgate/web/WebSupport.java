package com.vendorgate.web;

import com.vendorgate.cases.CaseService.Problem;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.web.ErrorResponse;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;

/** Clear error messages, and web addresses such as /cases/123 opening the app. */
public final class WebSupport {
    private WebSupport() {}

    @RestControllerAdvice
    static class Errors {
        private static final Logger log = LoggerFactory.getLogger(Errors.class);

        @ExceptionHandler(Problem.class)
        ResponseEntity<Map<String, String>> problem(Problem p) {
            return answer(p.status, p.getMessage());
        }

        @ExceptionHandler(MaxUploadSizeExceededException.class)
        ResponseEntity<Map<String, String>> tooBig(MaxUploadSizeExceededException e) {
            return answer(413, "That is too large. Each PDF can be up to 10 MB");
        }

        @ExceptionHandler(MethodArgumentTypeMismatchException.class)
        ResponseEntity<Map<String, String>> badValue(MethodArgumentTypeMismatchException e) {
            return answer(404, "Nothing was found at this address");
        }

        @ExceptionHandler(Exception.class)
        ResponseEntity<Map<String, String>> other(Exception e) {
            if (e instanceof ErrorResponse r) return answer(r.getStatusCode().value(), "The request could not be understood");
            log.error("Unexpected error", e);
            return answer(500, "Something went wrong on our side. Try again");
        }

        private static ResponseEntity<Map<String, String>> answer(int status, String message) {
            return ResponseEntity.status(status).body(Map.of("message", message));
        }
    }

    @Controller
    static class Pages {
        @GetMapping({"/new", "/cases/{id}", "/vendors", "/mailboxes", "/rules", "/respond/{token}"})
        String app() {
            return "forward:/index.html";
        }
    }
}
