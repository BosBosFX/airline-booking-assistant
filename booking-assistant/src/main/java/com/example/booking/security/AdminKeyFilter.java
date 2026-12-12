package com.example.booking.security;

import com.example.booking.config.AppProperties;
import com.example.booking.error.ErrorCode;
import com.example.booking.error.Problems;
import com.example.booking.logging.CorrelationIdFilter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.databind.json.JsonMapper;

/**
 * Requires the X-Admin-Key header on /api/admin/**. The comparison takes the same time whatever
 * part of the key is right. With no key configured nothing passes, so a forgotten setting closes
 * the endpoint instead of opening it. Nothing about the attempt is logged except the outcome.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10) // after CorrelationIdFilter, so the 401 has the id
public class AdminKeyFilter extends OncePerRequestFilter {

  static final String HEADER = "X-Admin-Key";

  private final byte[] expectedKey;
  private final JsonMapper jsonMapper;

  public AdminKeyFilter(AppProperties properties, JsonMapper jsonMapper) {
    String key = properties.admin().apiKey();
    this.expectedKey = key == null ? new byte[0] : key.getBytes(StandardCharsets.UTF_8);
    this.jsonMapper = jsonMapper;
  }

  @Override
  protected boolean shouldNotFilter(HttpServletRequest request) {
    return !request.getRequestURI().startsWith("/api/admin/");
  }

  @Override
  protected void doFilterInternal(
      HttpServletRequest request, HttpServletResponse response, FilterChain chain)
      throws ServletException, IOException {
    String given = request.getHeader(HEADER);
    boolean allowed =
        expectedKey.length > 0
            && given != null
            && MessageDigest.isEqual(expectedKey, given.getBytes(StandardCharsets.UTF_8));
    if (allowed) {
      chain.doFilter(request, response);
      return;
    }
    ProblemDetail problem =
        Problems.of(
            ErrorCode.UNAUTHORIZED, request.getRequestURI(), MDC.get(CorrelationIdFilter.MDC_KEY));
    response.setStatus(ErrorCode.UNAUTHORIZED.status().value());
    response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
    jsonMapper.writeValue(response.getOutputStream(), problem);
  }
}
