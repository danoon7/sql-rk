package com.qaztel;

import org.springframework.boot.CommandLineRunner;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.annotation.Bean;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;

import java.awt.Desktop;
import java.net.URI;

@SpringBootApplication
public class QazTelApplication {

    public static void main(String[] args) {
        SpringApplication.run(QazTelApplication.class, args);
    }

    @Bean
    CommandLineRunner initAdminCredentials(JdbcTemplate jdbc) {
        return args -> {
            try {
                jdbc.update("UPDATE subscribers SET email = 'admin', password_hash = '1234' WHERE role = 'ADMIN'");
                jdbc.update("UPDATE subscribers SET password_hash = '1234' WHERE role = 'USER'");
            } catch (Exception e) {
                System.err.println("Warning: could not auto-update credentials: " + e.getMessage());
            }
        };
    }

    @EventListener(ApplicationReadyEvent.class)
    public void openBrowserAfterStartup() {
        String url = "http://localhost:8080";
        try {
            String os = System.getProperty("os.name").toLowerCase();
            if (os.contains("win")) {
                new ProcessBuilder("cmd", "/c", "start", url).start();
            } else if (os.contains("mac")) {
                new ProcessBuilder("open", url).start();
            } else if (Desktop.isDesktopSupported()) {
                Desktop.getDesktop().browse(new URI(url));
            }
        } catch (Exception e) {
            System.out.println("Откройте вручную: " + url);
        }
    }
}
