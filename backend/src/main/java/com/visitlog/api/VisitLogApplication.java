package com.visitlog.api;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
public class VisitLogApplication {

    public static void main(String[] args) {
        SpringApplication.run(VisitLogApplication.class, args);
    }
}
