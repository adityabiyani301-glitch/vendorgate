package com.vendorgate;

import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import java.io.File;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.sql.DriverManager;
import java.sql.SQLException;
import org.apache.catalina.connector.Connector;
import org.apache.tomcat.util.threads.VirtualThreadExecutor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.tomcat.servlet.TomcatServletWebServerFactory;
import org.springframework.boot.web.server.WebServerFactoryCustomizer;
import org.springframework.context.annotation.Bean;

/**
 * Starts the app on your own computer together with its own PostgreSQL database.
 * The data stays in the folder given by LOCAL_DB_DIR, so it survives a restart.
 */
public class LocalApplication {
    private static final int PORT = 5433;

    /** There is no login, so only this computer can open the website, and not everybody in the same Wi-Fi. */
    static class OnlyHere {
        @Bean
        WebServerFactoryCustomizer<TomcatServletWebServerFactory> onlyHere(@Value("${server.port}") int port) {
            return server -> {
                server.setAddress(InetAddress.ofLiteral("127.0.0.1"));
                // "localhost" has two addresses, and a browser tries this one first. Some computers do not have it.
                if (!exists("::1")) return;
                Connector second = new Connector("HTTP/1.1");
                second.setPort(port);
                second.setProperty("address", "::1");
                second.getProtocolHandler().setExecutor(new VirtualThreadExecutor("tomcat-handler-"));
                server.addAdditionalConnectors(second);
            };
        }

        private static boolean exists(String address) {
            try (ServerSocket s = new ServerSocket()) {
                s.bind(new InetSocketAddress(InetAddress.ofLiteral(address), 0));
                return true;
            } catch (IOException e) {
                return false;
            }
        }
    }

    public static void main(String[] args) throws Exception {
        if (System.getenv("DATABASE_URL") == null) {
            File home = new File(System.getenv().getOrDefault("LOCAL_DB_DIR", "target/local-db")).getAbsoluteFile();
            File data = new File(home, "data");
            home.mkdirs();
            // Closing the window can leave the database running. In that case, use it again.
            if (!alreadyRunning(data)) {
                EmbeddedPostgres pg = EmbeddedPostgres.builder().setPort(PORT).setCleanDataDirectory(false)
                        .setDataDirectory(data).setOverrideWorkingDirectory(new File(home, "program")).start();
                Runtime.getRuntime().addShutdownHook(new Thread(() -> {
                    try {
                        pg.close();
                    } catch (Exception e) {
                        // The computer is closing the app anyway.
                    }
                }));
            }
            System.setProperty("app.database-url", url());
        }
        SpringApplication.run(new Class<?>[] {BackendApplication.class, OnlyHere.class}, args);
    }

    private static String url() {
        return "jdbc:postgresql://localhost:" + PORT + "/postgres?user=postgres";
    }

    private static boolean alreadyRunning(File data) throws Exception {
        try (var c = DriverManager.getConnection(url() + "&connectTimeout=3"); var s = c.createStatement();
             var r = s.executeQuery("show data_directory")) {
            r.next();
            if (new File(r.getString(1)).getCanonicalFile().equals(data.getCanonicalFile())) return true;
            throw new IllegalStateException("Another database is already using port " + PORT + ". Close it and start again.");
        } catch (SQLException e) {
            return false;
        }
    }
}
