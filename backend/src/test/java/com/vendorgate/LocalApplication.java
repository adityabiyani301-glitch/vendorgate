package com.vendorgate;

import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import java.io.File;
import java.sql.DriverManager;
import java.sql.SQLException;
import org.springframework.boot.SpringApplication;

/**
 * Starts the app on your own computer together with its own PostgreSQL database.
 * The data stays in the folder given by LOCAL_DB_DIR, so it survives a restart.
 */
public class LocalApplication {
    private static final int PORT = 5433;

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
        SpringApplication.run(BackendApplication.class, args);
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
