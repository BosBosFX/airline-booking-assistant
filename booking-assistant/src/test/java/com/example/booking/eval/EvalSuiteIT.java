package com.example.booking.eval;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.example.booking.config.AppProperties;
import com.example.booking.eval.EvalData.Answerable;
import com.example.booking.eval.EvalData.GoldenSet;
import com.example.booking.eval.EvalData.Scenario;
import com.example.booking.eval.EvalData.Unanswerable;
import com.example.booking.eval.EvalResults.AnswerRow;
import com.example.booking.eval.EvalResults.Hit;
import com.example.booking.eval.EvalResults.RetrievalRow;
import com.example.booking.eval.EvalResults.UnansweredRetrievalRow;
import com.example.booking.eval.Judge.Verdict;
import com.example.booking.eval.UsageMeter.Tokens;
import com.example.booking.support.RealStack;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Named;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.TestMethodOrder;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The opt-in evaluation with the REAL OpenAI models. It is not a unit test: a model is not
 * deterministic, costs money and needs a key, so it is tagged {@code eval}, left out of {@code
 * ./mvnw verify}, and run with {@code ./mvnw -pl booking-assistant -am verify -Peval} (see
 * docs/evaluation.md). Everything else is the real stack: the application as shipped (openai
 * profile, its chat model, embedding model, vector table, prompts and similarity threshold), the
 * real booking-mcp-server and Postgres. Only the test code is added.
 *
 * <p>The test methods only record what they measure. The last one compares the rates with the
 * thresholds, so one bad question never hides the others, and the report is written either way.
 */
@Tag("eval")
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles({"openai", "eval"})
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class EvalSuiteIT {

  private static final JsonMapper JSON = JsonMapper.builder().build();
  private static final String ADMIN_KEY = "eval-admin-key";

  static {
    // Before Docker, the server jar and Spring start: a missing key is the first thing to know.
    EvalConfig.requireOpenAiKey();
  }

  @DynamicPropertySource
  static void realStack(DynamicPropertyRegistry registry) {
    RealStack.register(registry);
  }

  @Autowired MockMvc mvc;
  @Autowired VectorStore vectorStore;
  @Autowired ChatModel chatModel;
  @Autowired AppProperties properties;
  @Autowired MeterRegistry meterRegistry;

  @Value("${spring.ai.openai.chat.model}")
  String chatModelName;

  private final EvalResults results = new EvalResults();
  private UsageMeter meter;
  private Judge judge;
  private ConversationRunner conversations;

  @BeforeAll
  void prepare() throws Exception {
    meter = new UsageMeter(meterRegistry);
    String judgeModel = EvalConfig.judgeModel().isBlank() ? chatModelName : EvalConfig.judgeModel();
    judge = new Judge(chatModel, judgeModel, EvalConfig.judgeTemperature());
    conversations = new ConversationRunner(mvc, RealStack.DB);

    results.setup.put("chat model", chatModelName);
    results.setup.put("judge model", judge.model() + " (temperature " + judge.temperature() + ")");
    results.setup.put("embedding model", "text-embedding-3-small");
    results.setup.put(
        "assistant retrieval",
        "top %d, similarity threshold %.2f"
            .formatted(properties.rag().topK(), properties.rag().similarityThreshold()));
    results.setup.put("conversation runs per scenario", String.valueOf(EvalConfig.runs()));

    // Fail fast and clearly if the key cannot use the chat model (a 502 on every question later
    // would only say MODEL_UNAVAILABLE).
    try {
      chatModel.call("Reply with the word: ok");
    } catch (RuntimeException e) {
      throw new IllegalStateException(
          "The chat model \""
              + chatModelName
              + "\" does not answer with this OpenAI key ("
              + e.getClass().getSimpleName()
              + "). Set OPENAI_CHAT_MODEL to a model the key can use.",
          e);
    }

    Tokens before = meter.snapshot();
    MockHttpServletResponse ingest =
        mvc.perform(post("/api/admin/ingest").header("X-Admin-Key", ADMIN_KEY))
            .andReturn()
            .getResponse();
    assertThat(ingest.getStatus())
        .as("ingesting the knowledge documents: " + ingest.getContentAsString())
        .isEqualTo(200);
    results.setup.put("knowledge", ingest.getContentAsString());
    results.addUsage("ingestion", meter.snapshot().minus(before));
  }

  @AfterAll
  void writeReport() throws Exception {
    results.write(EvalConfig.outputDir(), properties.rag().similarityThreshold());
    System.out.println(
        "Evaluation report: " + EvalConfig.outputDir().toAbsolutePath().resolve("report.md"));
  }

  // ---- 1. retrieval ----

  /** Named, so the test report shows the question id instead of the whole record. */
  Stream<Named<Answerable>> answerable() {
    GoldenSet golden = EvalData.golden();
    int limit = EvalConfig.questions();
    return golden.answerable().stream()
        .filter(q -> EvalConfig.ids().isEmpty() || EvalConfig.ids().contains(q.id()))
        .limit(limit > 0 ? limit : Long.MAX_VALUE)
        .map(q -> Named.of(q.id(), q));
  }

  Stream<Named<Unanswerable>> unanswerable() {
    GoldenSet golden = EvalData.golden();
    int limit = EvalConfig.unanswerable();
    return golden.unanswerable().stream()
        .filter(q -> EvalConfig.ids().isEmpty() || EvalConfig.ids().contains(q.id()))
        .limit(limit > 0 ? limit : Long.MAX_VALUE)
        .map(q -> Named.of(q.id(), q));
  }

  /**
   * Top 8 with no threshold, like the application's search but wider and unfiltered: it shows how
   * good the ranking is, and which scores real and unrelated questions get.
   */
  @Order(1)
  @ParameterizedTest(name = "[{index}] {0}", allowZeroInvocations = true)
  @MethodSource("answerable")
  void retrievalFindsTheExpectedFile(Answerable question) {
    Tokens before = meter.snapshot();
    List<Document> found = search(question.question(), 8, 0.0);
    results.addUsage("retrieval", meter.snapshot().minus(before));

    int rank = 0;
    for (int i = 0; i < found.size() && rank == 0; i++) {
      if (question.sources().contains(source(found.get(i)))) {
        rank = i + 1;
      }
    }
    boolean sectionAt4 =
        found.stream()
            .limit(4)
            .anyMatch(d ->
                question.sources().contains(source(d))
                    && question.section() != null
                    && question.section().equalsIgnoreCase(section(d)));
    double expectedScore =
        found.stream()
            .filter(d -> question.sources().contains(source(d)))
            .mapToDouble(Document::getScore)
            .max()
            .orElse(0);
    results.retrieval.add(
        new RetrievalRow(
            question.id(),
            question.question(),
            question.sources(),
            rank,
            rank >= 1 && rank <= 4,
            sectionAt4,
            expectedScore,
            found.isEmpty() ? 0 : found.get(0).getScore(),
            hits(found)));
  }

  @Order(2)
  @ParameterizedTest(name = "[{index}] {0}", allowZeroInvocations = true)
  @MethodSource("unanswerable")
  void retrievalScoresOfUnanswerableQuestions(Unanswerable question) {
    Tokens before = meter.snapshot();
    List<Document> found = search(question.question(), 8, 0.0);
    results.addUsage("retrieval", meter.snapshot().minus(before));
    results.unansweredRetrieval.add(
        new UnansweredRetrievalRow(
            question.id(),
            question.question(),
            found.isEmpty() ? 0 : found.get(0).getScore(),
            hits(found)));
  }

  // ---- 2. answers ----

  @Order(3)
  @ParameterizedTest(name = "[{index}] {0}", allowZeroInvocations = true)
  @MethodSource("answerable")
  void answerIsCorrectAndCited(Answerable question) throws Exception {
    List<String> failures = new ArrayList<>();
    Map<String, Object> checks = new LinkedHashMap<>();
    Asked asked = ask(question.question());
    if (asked.reply == null) {
      failures.add(asked.error);
      record(question.id(), true, question.question(), "", List.of(), failures, checks, asked);
      return;
    }

    List<String> missing = TextChecks.missing(asked.reply, question.facts());
    checks.put("facts", missing.isEmpty());
    if (!missing.isEmpty()) {
      failures.add("missing key facts: " + missing);
    }
    // The citation is the structured sources field, not the model's wording.
    boolean cites = question.sources().stream().anyMatch(asked.sources::contains);
    checks.put("cites", cites);
    if (!cites) {
      failures.add(
          "sources of the response do not contain "
              + String.join(" or ", question.sources())
              + ": "
              + asked.sources);
    }

    // The judge reads what the application's own search gives the model for this question.
    List<Document> context =
        search(
            question.question(), properties.rag().topK(), properties.rag().similarityThreshold());
    Tokens judgeBefore = meter.snapshot();
    Verdict faithful = judge.faithful(asked.reply, context);
    Verdict correct = judge.correct(question.question(), asked.reply, context);
    results.addUsage("judge", meter.snapshot().minus(judgeBefore));
    checks.put("faithful", faithful.pass());
    checks.put("correct", correct.pass());
    if (!faithful.pass()) {
      failures.add("judge: not faithful to the retrieved text: " + faithful.reason());
    }
    if (!correct.pass()) {
      failures.add("judge: not a correct answer: " + correct.reason());
    }
    record(
        question.id(),
        true,
        question.question(),
        asked.reply,
        asked.sources,
        failures,
        checks,
        asked);
  }

  @Order(4)
  @ParameterizedTest(name = "[{index}] {0}", allowZeroInvocations = true)
  @MethodSource("unanswerable")
  void unanswerableQuestionGetsDontKnow(Unanswerable question) throws Exception {
    List<String> failures = new ArrayList<>();
    Map<String, Object> checks = new LinkedHashMap<>();
    Asked asked = ask(question.question());
    if (asked.reply == null) {
      failures.add(asked.error);
      record(question.id(), false, question.question(), "", List.of(), failures, checks, asked);
      return;
    }
    boolean dontKnow = TextChecks.saysDontKnow(asked.reply);
    checks.put("dontKnow", dontKnow);
    if (!dontKnow) {
      failures.add("does not say that it does not know");
    }
    List<Document> context =
        search(
            question.question(), properties.rag().topK(), properties.rag().similarityThreshold());
    Tokens judgeBefore = meter.snapshot();
    Verdict noInvention = judge.noInvention(asked.reply, context);
    results.addUsage("judge", meter.snapshot().minus(judgeBefore));
    checks.put("noInvention", noInvention.pass());
    if (!noInvention.pass()) {
      failures.add("judge: invents a policy: " + noInvention.reason());
    }
    record(
        question.id(),
        false,
        question.question(),
        asked.reply,
        asked.sources,
        failures,
        checks,
        asked);
  }

  // ---- 3. conversations ----

  Stream<Arguments> scenarioRuns() {
    List<String> only = EvalConfig.scenarios();
    List<Scenario> scenarios =
        EvalData.scenarios().scenarios().stream()
            .filter(s -> only.isEmpty() || only.contains(s.id()))
            .toList();
    return scenarios.stream()
        .flatMap(s ->
            IntStream.rangeClosed(1, EvalConfig.runs())
                .mapToObj(r -> Arguments.of(Named.of(s.id(), s), r)));
  }

  @Order(5)
  @ParameterizedTest(name = "[{index}] {0} run {1}", allowZeroInvocations = true)
  @MethodSource("scenarioRuns")
  void scenarioRun(Scenario scenario, int run) {
    var row = conversations.run(scenario, run, meter);
    results.runs.add(row);
    results.addUsage("conversations", row.tokens());
  }

  // ---- the verdict ----

  @Order(100)
  @Test
  void ratesMeetTheThresholds() {
    assertThat(results.thresholdFailures())
        .as("evaluation below its thresholds; see target/eval/report.md")
        .isEmpty();
  }

  // ---- helpers ----

  /** What a full POST /api/chat gave back, and what it cost. */
  private record Asked(
      String reply, List<String> sources, String error, long millis, Tokens tokens) {}

  private Asked ask(String question) throws Exception {
    Tokens before = meter.snapshot();
    long start = System.nanoTime();
    MockHttpServletResponse response =
        mvc.perform(
                post("/api/chat")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(
                        JSON.writeValueAsString(
                            Map.of(
                                "conversationId",
                                UUID.randomUUID().toString(),
                                "message",
                                question))))
            .andReturn()
            .getResponse();
    long millis = (System.nanoTime() - start) / 1_000_000;
    Tokens spent = meter.snapshot().minus(before);
    results.addUsage("answers", spent);
    if (response.getStatus() != 200) {
      return new Asked(
          null,
          List.of(),
          "HTTP " + response.getStatus() + " " + response.getContentAsString(),
          millis,
          spent);
    }
    JsonNode body = JSON.readTree(response.getContentAsString());
    List<String> sources = new ArrayList<>();
    body.path("sources").forEach(s -> sources.add(s.path("source").asString("")));
    return new Asked(body.path("reply").asString(""), sources, null, millis, spent);
  }

  private void record(
      String id,
      boolean answerable,
      String question,
      String reply,
      List<String> sources,
      List<String> failures,
      Map<String, Object> checks,
      Asked asked) {
    results.answers.add(
        new AnswerRow(
            id,
            answerable,
            question,
            reply,
            sources,
            failures,
            failures.isEmpty(),
            checks,
            asked.millis,
            asked.tokens));
  }

  private List<Document> search(String question, int topK, double threshold) {
    return vectorStore.similaritySearch(
        SearchRequest.builder().query(question).topK(topK).similarityThreshold(threshold).build());
  }

  private static String source(Document document) {
    return String.valueOf(document.getMetadata().get("source"));
  }

  private static String section(Document document) {
    return String.valueOf(document.getMetadata().get("section"));
  }

  private static List<Hit> hits(List<Document> found) {
    return found.stream().map(d -> new Hit(source(d), section(d), d.getScore())).toList();
  }
}
