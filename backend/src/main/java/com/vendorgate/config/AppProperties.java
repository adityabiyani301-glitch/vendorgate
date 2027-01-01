package com.vendorgate.config;

import java.time.Duration;
import java.util.List;
import java.util.stream.Stream;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("app")
public record AppProperties(String databaseUrl, String publicUrl, String adminPin, int workers, int maxPages,
                            int maxFilesPerRequest, Ai ai, Mail mail, Reminders reminders) {
    public AppProperties {
        publicUrl = address(publicUrl);
    }

    /** A web address without a slash at its end, or an empty text. Railway leaves out the beginning. */
    public static String address(String text) {
        if (text == null || text.isBlank()) return "";
        String a = text.strip().replaceAll("/+$", "");
        return a.contains("://") ? a : "https://" + a;
    }

    /** True when other people can open the website, and not only this computer. */
    public boolean online() {
        return publicUrl != null && !publicUrl.isBlank() && !publicUrl.matches("(?i)https?://(localhost|127\\.0\\.0\\.1)([:/].*)?");
    }

    /** Ask a silent vendor again after this long, at most this many times. */
    public record Reminders(Duration after, int max) {}

    /** @param backupModels tried in this order when the first model has no calls left or is overloaded */
    public record Ai(String apiKey, String model, List<String> backupModels, String baseUrl, int dailyLimit, int timeoutSeconds) {
        public List<String> models() {
            return Stream.concat(Stream.of(model), backupModels == null ? Stream.empty() : backupModels.stream())
                    .map(String::strip).filter(m -> !m.isEmpty()).distinct().toList();
        }
    }

    public record Mail(String apiKey, String from, String redirectTo, String baseUrl) {
        public boolean canSend() {
            return filled(apiKey) && filled(from) && filled(redirectTo);
        }

        private static boolean filled(String s) {
            return s != null && !s.isBlank();
        }
    }
}
