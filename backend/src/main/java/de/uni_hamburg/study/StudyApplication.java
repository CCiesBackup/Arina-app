package de.uni_hamburg.study;

import java.nio.file.Path;
import java.time.Clock;
import java.time.ZoneId;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication(exclude = org.springframework.boot.autoconfigure.security.servlet.UserDetailsServiceAutoConfiguration.class)
@EnableScheduling
@EnableConfigurationProperties(StudyApplication.Options.class)
public class StudyApplication {
    public static void main(String[] args) {
        SpringApplication.run(StudyApplication.class, args);
    }

    @Bean
    Clock clock() { return Clock.systemUTC(); }

    @ConfigurationProperties("study")
    public record Options(Path contentDir, Path videoDir, Path backupDir, Path logo, Path pdfFont,
                          int maxVideoMb, String mediaMode, int sessionMinutes, boolean secureCookie,
                          String accessCode, ZoneId reportZone) {
        public Options {
            if (sessionMinutes < 1 || maxVideoMb < 1 || !java.util.Set.of("blob", "stream").contains(mediaMode)) {
                throw new IllegalArgumentException("Invalid study runtime settings");
            }
        }
    }
}
