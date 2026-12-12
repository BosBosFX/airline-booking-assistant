package com.example.booking.web;

import com.example.booking.config.AppProperties;
import com.example.booking.logging.CorrelationIdFilter;
import java.util.List;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration
class CorsConfig implements WebMvcConfigurer {

  private final List<String> allowedOrigins;

  CorsConfig(AppProperties properties) {
    this.allowedOrigins = properties.cors().allowedOrigins();
  }

  @Override
  public void addCorsMappings(CorsRegistry registry) {
    // A mapping with an empty origin list would fall back to Spring's permissive defaults,
    // so with no configured origin we register nothing and browsers on other origins are refused.
    if (allowedOrigins.isEmpty()) {
      return;
    }
    registry
        .addMapping("/api/**")
        .allowedOrigins(allowedOrigins.toArray(String[]::new))
        .allowedMethods("GET", "POST", "OPTIONS")
        .allowedHeaders("Content-Type", CorrelationIdFilter.HEADER)
        .exposedHeaders(CorrelationIdFilter.HEADER);
  }
}
