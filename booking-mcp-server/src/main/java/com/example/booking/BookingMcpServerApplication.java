package com.example.booking;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

@SpringBootApplication
@ConfigurationPropertiesScan
public class BookingMcpServerApplication {

  public static void main(String[] args) {
    SpringApplication.run(BookingMcpServerApplication.class, args);
  }
}
