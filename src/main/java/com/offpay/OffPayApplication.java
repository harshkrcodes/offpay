package com.offpay;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

@SpringBootApplication
@ConfigurationPropertiesScan
public class OffPayApplication {

    public static void main(String[] args) {
        SpringApplication.run(OffPayApplication.class, args);
    }
}
