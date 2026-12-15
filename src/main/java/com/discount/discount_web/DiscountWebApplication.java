package com.discount.discount_web;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
public class DiscountWebApplication {

    public static void main(String[] args) {
        SpringApplication.run(DiscountWebApplication.class, args);
    }

}