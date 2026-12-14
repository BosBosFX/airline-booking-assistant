package com.example.booking.support;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.ai.document.Document;
import org.springframework.ai.embedding.Embedding;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.embedding.EmbeddingRequest;
import org.springframework.ai.embedding.EmbeddingResponse;

/**
 * An EmbeddingModel for tests: no network, same text gives the same vector. Each topic (baggage,
 * refund, check-in, ...) owns one dimension, and a text's vector counts the topic keywords it
 * contains. So a question about cabin bags is close to the baggage chunks and far from the rest,
 * and a question with no topic keyword is close to nothing, which is what the "I don't know" path
 * needs. A text with no keyword still gets a vector that is not all zeros (one hashed dimension),
 * because cosine distance is undefined for a zero vector.
 *
 * <p>The vector size comes from the configured pgvector dimensions, like with a real model, so a
 * test that switches table and dimensions needs no other change.
 */
public class KeywordEmbeddingModel implements EmbeddingModel {

  private static final List<List<String>> TOPICS =
      List.of(
          List.of("bag", "luggage", "suitcase", "carry-on", "cabin", "kg", "overweight"),
          List.of("refund", "cancel", "money back", "reimburs"),
          List.of("check-in", "check in", "boarding", "gate"),
          List.of("change", "rename", "correction", "transfer"),
          List.of("wheelchair", "assistance", "mobility", "medical", "impairment"),
          List.of("fare", "saver", "flex", "business"),
          List.of("cutoff", "passengers per", "offer", "expire", "book"),
          // Contact and support. Not just "support": most documents say "customer support" in
          // passing, which must not pull them towards this topic. "first reply" belongs to the
          // Response times section only: without it that section ties with two other chunks that
          // have one contact keyword, and the database picks any of the tied chunks for the last
          // top-k places.
          List.of(
              "human",
              "person",
              "talk to",
              "speak to",
              "ticket",
              "support take",
              "working days",
              "first reply"));

  /** Topic dimensions are 0..15; the hashed fallback dimension is above them. */
  private static final int FIRST_HASH_DIMENSION = 16;

  private final int dimensions;
  private final AtomicInteger calls = new AtomicInteger();
  private volatile RuntimeException failure;

  public KeywordEmbeddingModel(int dimensions) {
    this.dimensions = dimensions;
  }

  /** Makes every following call fail, like a provider that is down. */
  public void failWith(RuntimeException failure) {
    this.failure = failure;
  }

  public void reset() {
    failure = null;
    calls.set(0);
  }

  /** How many embedding requests were made (a batch counts once). */
  public int calls() {
    return calls.get();
  }

  @Override
  public EmbeddingResponse call(EmbeddingRequest request) {
    calls.incrementAndGet();
    if (failure != null) {
      throw failure;
    }
    List<Embedding> embeddings = new ArrayList<>();
    for (String text : request.getInstructions()) {
      embeddings.add(new Embedding(vector(text), embeddings.size()));
    }
    return new EmbeddingResponse(embeddings);
  }

  @Override
  public float[] embed(Document document) {
    return vector(document.getText());
  }

  @Override
  public int dimensions() {
    return dimensions;
  }

  private float[] vector(String text) {
    String lower = text.toLowerCase(Locale.ROOT);
    float[] vector = new float[dimensions];
    boolean anyTopic = false;
    for (int topic = 0; topic < TOPICS.size(); topic++) {
      for (String keyword : TOPICS.get(topic)) {
        if (lower.contains(keyword)) {
          vector[topic] += 1;
          anyTopic = true;
        }
      }
    }
    if (!anyTopic) {
      int hashed =
          FIRST_HASH_DIMENSION + Math.floorMod(lower.hashCode(), dimensions - FIRST_HASH_DIMENSION);
      vector[hashed] = 1;
    }
    return vector;
  }
}
