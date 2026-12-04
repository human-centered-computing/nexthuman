package org.hcc.nexthuman;

import java.time.Clock;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;

@SpringBootApplication
public class NextHumanApplication {

    public static void main(String[] args) {
        SpringApplication.run(NextHumanApplication.class, args);
    }

    @Bean
    Clock systemUtcClock() {
        return Clock.systemUTC();
    }
}
