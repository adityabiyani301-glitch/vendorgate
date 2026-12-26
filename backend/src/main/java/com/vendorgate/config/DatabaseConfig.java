package com.vendorgate.config;

import com.zaxxer.hikari.HikariDataSource;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import javax.sql.DataSource;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Accepts the connection text exactly as Neon shows it (postgresql://user:password@host/db). */
@Configuration
public class DatabaseConfig {

    @Bean
    DataSource dataSource(AppProperties props) {
        String url = props.databaseUrl();
        if (url == null || url.isBlank()) {
            throw new IllegalStateException("DATABASE_URL is not set. To run on your own computer use start.cmd, "
                    + "which starts a local database for you.");
        }
        HikariDataSource ds = new HikariDataSource();
        if (url.startsWith("jdbc:")) {
            ds.setJdbcUrl(url);
        } else {
            URI u = URI.create(url.trim());
            String[] login = u.getRawUserInfo().split(":", 2);
            ds.setUsername(decode(login[0]));
            ds.setPassword(login.length > 1 ? decode(login[1]) : "");
            ds.setJdbcUrl("jdbc:postgresql://" + u.getHost() + (u.getPort() > 0 ? ":" + u.getPort() : "") + u.getPath()
                    + "?sslmode=require");
        }
        // Few connections, and none kept open when idle, so the free online database can go to sleep.
        ds.setMaximumPoolSize(6);
        ds.setMinimumIdle(0);
        ds.setIdleTimeout(60_000);
        ds.setConnectionTimeout(30_000);
        return ds;
    }

    private static String decode(String s) {
        return URLDecoder.decode(s.replace("+", "%2B"), StandardCharsets.UTF_8);
    }
}
