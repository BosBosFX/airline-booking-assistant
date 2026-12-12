package com.example.booking.config;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * The assistant's own settings (everything under {@code app.}).
 *
 * @param mcp how to call the booking MCP server
 * @param cors browser origins allowed to call the API
 * @param admin the key for the admin endpoints
 * @param rag how many knowledge chunks to retrieve and how similar they must be
 * @param knowledge when the knowledge documents are loaded into the vector store
 */
@Validated
@ConfigurationProperties("app")
public record AppProperties(
    @Valid Mcp mcp, Cors cors, Admin admin, @Valid Rag rag, Knowledge knowledge) {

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

  /**
   * @param apiKey expected in X-Admin-Key. Blank means the admin endpoints always answer 401 (fail
   *     closed), so forgetting to set it never leaves them open.
   */
  public record Admin(String apiKey) {}

  /**
   * @param topK at most this many chunks go into one prompt
   * @param similarityThreshold chunks below this cosine similarity (0 to 1) are dropped, so an
   *     unrelated question gets an empty context and the model says it does not know
   */
  public record Rag(
      @Positive int topK, @DecimalMin("0.0") @DecimalMax("1.0") double similarityThreshold) {}

  /**
   * @param ingestOnStartup load the documents at start-up, but only when the vector table is empty
   */
  public record Knowledge(boolean ingestOnStartup) {}
}
