package com.example.booking.eval;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.DistributionSummary;
import io.micrometer.core.instrument.Meter;
import io.micrometer.core.instrument.MeterRegistry;

/**
 * Token counts from the metric that Spring AI records for every model call ({@code
 * gen_ai.client.token.usage}). The suite runs one call at a time, so the difference between two
 * snapshots is the cost of what happened in between. Reading the metric means no decorator around
 * the chat model, so the assistant under test is exactly the one that ships.
 */
final class UsageMeter {

  /** Tokens of chat models and of embedding models, as they are billed separately. */
  record Tokens(long chatInput, long chatOutput, long embeddingInput) {

    static final Tokens ZERO = new Tokens(0, 0, 0);

    Tokens minus(Tokens other) {
      return new Tokens(
          chatInput - other.chatInput,
          chatOutput - other.chatOutput,
          embeddingInput - other.embeddingInput);
    }

    Tokens plus(Tokens other) {
      return new Tokens(
          chatInput + other.chatInput,
          chatOutput + other.chatOutput,
          embeddingInput + other.embeddingInput);
    }
  }

  private static final String METER = "gen_ai.client.token.usage";

  private final MeterRegistry registry;

  UsageMeter(MeterRegistry registry) {
    this.registry = registry;
  }

  /** Spring AI records tokens as a counter; a summary would also do. */
  private static double amountOf(Meter meter) {
    if (meter instanceof Counter counter) {
      return counter.count();
    }
    if (meter instanceof DistributionSummary summary) {
      return summary.totalAmount();
    }
    return 0;
  }

  Tokens snapshot() {
    long chatIn = 0;
    long chatOut = 0;
    long embeddingIn = 0;
    for (Meter summary : registry.find(METER).meters()) {
      String operation = summary.getId().getTag("gen_ai.operation.name");
      String type = summary.getId().getTag("gen_ai.token.type");
      long amount = Math.round(amountOf(summary));
      if ("chat".equals(operation) && "input".equals(type)) {
        chatIn += amount;
      } else if ("chat".equals(operation) && "output".equals(type)) {
        chatOut += amount;
      } else if ("embedding".equals(operation) && "input".equals(type)) {
        embeddingIn += amount;
      }
    }
    return new Tokens(chatIn, chatOut, embeddingIn);
  }
}
