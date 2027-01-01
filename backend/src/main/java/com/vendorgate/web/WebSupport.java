package com.vendorgate.web;

import com.vendorgate.cases.CaseService.Problem;
import com.vendorgate.config.DatabaseConfig;
import com.vendorgate.docs.Limits;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.time.Duration;
import java.util.Map;
import org.apache.tomcat.util.http.InvalidParameterException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.stereotype.Component;
import org.springframework.stereotype.Controller;
import org.springframework.web.ErrorResponse;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.MultipartException;
import org.springframework.web.servlet.ModelAndView;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import org.springframework.web.servlet.resource.NoResourceFoundException;
import org.springframework.web.util.DisconnectedClientHelper;

/** Clear error messages, and web addresses such as /cases/123 opening the app. */
public final class WebSupport {
    private WebSupport() {}

    @RestControllerAdvice
    static class Errors {
        private static final Logger log = LoggerFactory.getLogger(Errors.class);
        private static final String NOT_UNDERSTOOD = "The request could not be understood", NOT_FOUND = "Nothing was found at this address";

        @ExceptionHandler(Problem.class)
        ResponseEntity<Map<String, String>> problem(Problem p) {
            return answer(p.status, p.getMessage());
        }

        @ExceptionHandler(MaxUploadSizeExceededException.class)
        ResponseEntity<Map<String, String>> tooBig(MaxUploadSizeExceededException e) {
            return answer(413, "That is too large. Each file can be up to 10 MB");
        }

        @ExceptionHandler(MethodArgumentTypeMismatchException.class)
        ResponseEntity<Map<String, String>> badValue(MethodArgumentTypeMismatchException e) {
            return answer(404, NOT_FOUND);
        }

        /** Somebody who mistyped an address gets the page that says so, with the way back to the dashboard. */
        @ExceptionHandler(NoResourceFoundException.class)
        Object nowhere(HttpServletRequest q, HttpServletResponse s) {
            String wants = q.getHeader(HttpHeaders.ACCEPT);
            if (wants == null || !wants.contains(MediaType.TEXT_HTML_VALUE) || q.getRequestURI().startsWith("/api/")) return answer(404, NOT_FOUND);
            s.setStatus(404);
            return new ModelAndView("forward:/index.html");
        }

        /** Broken JSON, an upload that was cut off, or an address with letters that do not exist. Nothing is wrong on this side. */
        @ExceptionHandler({HttpMessageNotReadableException.class, MultipartException.class, InvalidParameterException.class})
        ResponseEntity<Map<String, String>> broken(Exception e) {
            return answer(400, NOT_UNDERSTOOD);
        }

        @ExceptionHandler(Limits.Busy.class)
        ResponseEntity<Map<String, String>> busy(Limits.Busy e) {
            return later("Too many files are being worked on at the moment. Try again in a minute");
        }

        @ExceptionHandler(Limits.Unreadable.class)
        ResponseEntity<Map<String, String>> unreadable(Limits.Unreadable e) {
            return answer(422, "This file " + e.is);
        }

        @ExceptionHandler(Exception.class)
        ResponseEntity<Map<String, String>> other(Exception e) {
            // Somebody closed the page while the answer was on its way.
            if (DisconnectedClientHelper.isClientDisconnectedException(e)) return null;
            if (e instanceof ErrorResponse r) return answer(r.getStatusCode().value(), NOT_UNDERSTOOD);
            if (DatabaseConfig.badLetters(e)) return answer(400, NOT_UNDERSTOOD);
            if (DatabaseConfig.gone(e)) {
                log.warn("The database cannot be reached: {}", e.toString());
                return later("The database cannot be reached at the moment. Try again in a minute");
            }
            if (DatabaseConfig.full(e)) {
                log.error("The database is full", e);
                return answer(507, DatabaseConfig.FULL);
            }
            log.error("Unexpected error", e);
            return answer(500, "Something went wrong on our side. Try again");
        }

        /** The kind is said here, or somebody who only accepts web pages would get an error about the error. */
        private static ResponseEntity<Map<String, String>> answer(int status, String message) {
            return ResponseEntity.status(status).contentType(MediaType.APPLICATION_JSON).body(Map.of("message", message));
        }

        private static ResponseEntity<Map<String, String>> later(String message) {
            return ResponseEntity.status(503).contentType(MediaType.APPLICATION_JSON).header(HttpHeaders.RETRY_AFTER, "30").body(Map.of("message", message));
        }
    }

    /**
     * The program of the website and its styles get another name with every change. So a browser can keep them, and the
     * server does not have to send them again for every page that somebody opens. All other files are asked for every time.
     */
    @Component
    static class Kept implements WebMvcConfigurer {
        @Override
        public void addResourceHandlers(ResourceHandlerRegistry registry) {
            registry.addResourceHandler("/assets/**").addResourceLocations("classpath:/static/assets/")
                    .setCacheControl(CacheControl.maxAge(Duration.ofDays(365)).cachePublic().immutable());
        }
    }

    @Controller
    static class Pages {
        @GetMapping({"/new", "/cases/{id}", "/vendors", "/fraud-list", "/mailboxes", "/rules", "/about", "/respond/{token}"})
        String app() {
            return "forward:/index.html";
        }
    }
}
