package com.damianp.payflow;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
public class PayflowLedgerApplication {

    public static void main(String[] args) {
        SpringApplication.run(PayflowLedgerApplication.class, args);
    }
}
