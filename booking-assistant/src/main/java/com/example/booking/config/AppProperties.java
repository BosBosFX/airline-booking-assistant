package com.example.booking.config;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * The assistant's own settings (everything under {@code app.}).
 *
 * @param mcp how to call the booking MCP server
 * @param cors browser origins allowed to call the API
 */
@Validated
@ConfigurationProperties("app")
public record AppProperties(@Valid Mcp mcp, Cors cors) {

  /**
   * @param apiKey sent as X-API-Key to the MCP server. No default, so a missing key stops the start
   *     instead of failing on the first tool call.
   */
  public record Mcp(@NotBlank String apiKey) {}

  /**
   * @param allowedOrigins empty means no cross-origin calls
   */
  public record Cors(List<String> allowedOrigins) {
    public Cors {
      allowedOrigins = allowedOrigins == null ? List.of() : List.copyOf(allowedOrigins);
    }
  }
}
