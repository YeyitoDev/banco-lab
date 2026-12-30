package com.bancolab;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

@SpringBootApplication
@ConfigurationPropertiesScan
public class BancoLabApplication {
    public static void main(String[] args) {
        SpringApplication.run(BancoLabApplication.class, args);
    }
}
