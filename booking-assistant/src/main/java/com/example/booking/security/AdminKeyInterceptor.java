package com.example.booking.security;

import com.example.booking.config.AppProperties;
import com.example.booking.error.AdminUnauthorizedException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

/**
 * Requires the X-Admin-Key header on the admin endpoints. It is an MVC interceptor registered for
 * {@code /api/admin/**} (see {@link AdminKeyConfig}), not a servlet filter, on purpose: the
 * interceptor is matched by the same code that routes the request to the controller, on the decoded
 * path without {@code ;params}. A filter that looked at the raw URI could be bypassed by {@code
 * /api/%61dmin/ingest} or {@code /api/admin;x=1/ingest}, which MVC still routes to ingest.
 *
 * <p>The comparison takes the same time whatever part of the key is right. With no key configured
 * nothing passes, so a forgotten setting closes the endpoint instead of opening it. A refusal is an
 * exception that the error handler turns into the 401 ProblemDetail.
 */
@Component
public class AdminKeyInterceptor implements HandlerInterceptor {

  static final String HEADER = "X-Admin-Key";

  private final byte[] expectedKey;

  public AdminKeyInterceptor(AppProperties properties) {
    String key = properties.admin().apiKey();
    this.expectedKey = key == null ? new byte[0] : key.getBytes(StandardCharsets.UTF_8);
  }

  @Override
  public boolean preHandle(
      HttpServletRequest request, HttpServletResponse response, Object handler) {
    String given = request.getHeader(HEADER);
    boolean allowed =
        expectedKey.length > 0
            && given != null
            && MessageDigest.isEqual(expectedKey, given.getBytes(StandardCharsets.UTF_8));
    if (!allowed) {
      throw new AdminUnauthorizedException();
    }
    return true;
  }
}
