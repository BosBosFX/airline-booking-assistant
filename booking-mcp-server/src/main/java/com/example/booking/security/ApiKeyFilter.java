package com.example.booking.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Every request needs the X-API-Key header, except the health check. The MCP transport has no
 * authentication of its own. If no key is configured the filter rejects everything (fail closed).
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10) // after CorrelationIdFilter, so rejections have an id
public class ApiKeyFilter extends OncePerRequestFilter {

  static final String HEADER = "X-API-Key";

  private static final Logger log = LoggerFactory.getLogger(ApiKeyFilter.class);

  private final byte[] expectedKey;

  public ApiKeyFilter(@Value("${app.security.api-key:}") String apiKey) {
    this.expectedKey = apiKey.getBytes(StandardCharsets.UTF_8);
  }

  @Override
  protected void doFilterInternal(
      HttpServletRequest request, HttpServletResponse response, FilterChain chain)
      throws ServletException, IOException {
    if (isHealthCheck(request) || isKeyValid(request.getHeader(HEADER))) {
      chain.doFilter(request, response);
      return;
    }
    // Never log the key or what was sent, only that we said no.
    log.warn("Request rejected: missing or invalid API key");
    response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
  }

  private boolean isKeyValid(String presented) {
    if (expectedKey.length == 0 || presented == null) {
      return false;
    }
    // isEqual takes the same time wherever the first difference is.
    return MessageDigest.isEqual(expectedKey, presented.getBytes(StandardCharsets.UTF_8));
  }

  /**
   * The servlet path is already decoded and normalised by the container. The raw URI is not:
   * "/actuator/health/../mcp" would otherwise slip through.
   */
  private static boolean isHealthCheck(HttpServletRequest request) {
    String path = request.getServletPath();
    return path.equals("/actuator/health") || path.startsWith("/actuator/health/");
  }
}
