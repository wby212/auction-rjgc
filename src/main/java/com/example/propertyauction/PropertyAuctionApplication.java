package com.example.propertyauction;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
public class PropertyAuctionApplication {

    public static void main(String[] args) {
        SpringApplication.run(PropertyAuctionApplication.class, args);
    }
}
