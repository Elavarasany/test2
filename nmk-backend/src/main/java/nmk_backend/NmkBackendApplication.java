package nmk_backend;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.boot.security.autoconfigure.UserDetailsServiceAutoConfiguration;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableAsync(exclude = UserDetailsServiceAutoConfiguration.class)
@EnableScheduling
public class NmkBackendApplication {

    public static void main(String[] args) {
        SpringApplication.run(NmkBackendApplication.class, args);
    }
}