package com.vendorgate.web;

import com.vendorgate.docs.Limits;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Set;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/** Stands before every address of the website and of the app. */
@Component
class Guard extends OncePerRequestFilter {
    private static final Set<String> ONLY_LOOKING = Set.of("GET", "HEAD", "OPTIONS");
    /** How many seconds a person at a screen waits for a busy server before it says so. */
    private static final int PATIENCE = 60;
    /** More than anybody types: the longest text in every field of every document. Files have limits of their own. */
    private static final int MOST_TYPED = 100_000;
    /** The website loads nothing from elsewhere. So a script that somebody smuggles in cannot do that either. */
    private static final String WEBSITE = "default-src 'self'; img-src 'self' data: blob:; style-src 'self' 'unsafe-inline'; frame-src 'self' blob:; object-src 'self' blob:; "
            + "base-uri 'none'; form-action 'self'; frame-ancestors 'self'";

    @Override
    protected void doFilterInternal(HttpServletRequest q, HttpServletResponse s, FilterChain chain) throws IOException, ServletException {
        s.setHeader("X-Content-Type-Options", "nosniff");
        s.setHeader("X-Frame-Options", "SAMEORIGIN");
        // The address of a vendor's own page is its key, so other websites must not be told about it.
        s.setHeader("Referrer-Policy", "no-referrer");
        s.setHeader("Content-Security-Policy", q.getRequestURI().startsWith("/api/") ? "frame-ancestors 'self'" : WEBSITE);
        if ("https".equals(q.getHeader("X-Forwarded-Proto"))) s.setHeader("Strict-Transport-Security", "max-age=31536000");
        boolean looking = ONLY_LOOKING.contains(q.getMethod());
        // There is no login, so any other website that is open in the same browser could press the buttons of this one.
        if (!looking && "cross-site".equals(q.getHeader("Sec-Fetch-Site"))) {
            refuse(s, 403, "This can only be done on the website itself");
            return;
        }
        // The page for errors has nothing to say when there was none.
        if (q.getRequestURI().equals("/error")) {
            refuse(s, 404, "Nothing was found at this address");
            return;
        }
        boolean files = q.getContentType() != null && q.getContentType().toLowerCase().startsWith("multipart/");
        if (!looking && !files && q.getContentLengthLong() > MOST_TYPED) {
            refuse(s, 413, "That is too large");
            return;
        }
        HttpServletRequest limited = looking || files ? q : new Short(q);
        if (!looking && !Room.SENDING.enter()) {
            s.setHeader("Retry-After", "30");
            refuse(s, 503, "Too many files are being worked on at the moment. Try again in a minute");
            return;
        }
        // The large downloads are on the disk already.
        Answer answer = q.getRequestURI().startsWith("/api/") && !q.getRequestURI().endsWith(".zip") ? new Answer(s) : null;
        try {
            try {
                ScopedValue.where(Limits.PATIENCE, PATIENCE).call(() -> {
                    chain.doFilter(limited, answer == null ? s : answer);
                    return null;
                });
            } finally {
                if (!looking) Room.SENDING.leave();
            }
            if (answer != null) answer.send();
        } catch (IOException | ServletException | RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new ServletException(e);
        } finally {
            if (answer != null) answer.forget();
        }
    }

    private static void refuse(HttpServletResponse s, int status, String message) throws IOException {
        s.setStatus(status);
        s.setContentType("application/json");
        s.getWriter().write("{\"message\":\"" + message + "\"}");
    }

    /** A request that ends after so many bytes, also when it did not say how long it is. */
    private static final class Short extends HttpServletRequestWrapper {
        Short(HttpServletRequest q) {
            super(q);
        }

        @Override
        public ServletInputStream getInputStream() throws IOException {
            ServletInputStream in = super.getInputStream();
            return new ServletInputStream() {
                private int read;

                private int count(int n) throws IOException {
                    if (n > 0 && (read += n) > MOST_TYPED) throw new IOException("The request is too long");
                    return n;
                }

                @Override
                public int read() throws IOException {
                    int b = in.read();
                    if (b >= 0) count(1);
                    return b;
                }

                @Override
                public int read(byte[] b, int from, int length) throws IOException {
                    return count(in.read(b, from, length));
                }

                @Override
                public boolean isFinished() {
                    return in.isFinished();
                }

                @Override
                public boolean isReady() {
                    return in.isReady();
                }

                @Override
                public void setReadListener(ReadListener listener) {
                    in.setReadListener(listener);
                }
            };
        }
    }
}
