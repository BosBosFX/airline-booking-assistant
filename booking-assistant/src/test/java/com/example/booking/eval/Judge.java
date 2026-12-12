package com.example.booking.eval;

import java.util.List;
import java.util.Locale;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.evaluation.FactCheckingEvaluator;
import org.springframework.ai.chat.evaluation.RelevancyEvaluator;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.prompt.PromptTemplate;
import org.springframework.ai.document.Document;
import org.springframework.ai.evaluation.EvaluationRequest;
import org.springframework.ai.openai.OpenAiChatOptions;

/**
 * LLM-as-judge on top of the Spring AI 2.1 evaluators ({@link FactCheckingEvaluator} and {@link
 * RelevancyEvaluator}, with our own pinned prompts instead of their generic ones). The evaluators
 * answer only yes or no and give no reason, so a "no" costs one more short call that asks the judge
 * to explain; that is what the report shows next to the failure.
 *
 * <p>The judge is a different job from the assistant: it never sees the system prompt or the tools,
 * only the retrieved text and the answer. It runs at temperature 0 when the model accepts one (the
 * GPT-5 family and the o-series reject it, as the application's own config notes).
 */
final class Judge {

  /** Faithfulness: nothing in the answer may go beyond the retrieved text. */
  static final String FAITHFUL_PROMPT =
      """
      You are a strict grader. Decide whether the facts in the claim are supported by the document.
      Facts are numbers, times, amounts, conditions, rules, and who to contact. A fact is supported if the document states it or directly implies it.
      Do not judge the claim for anything else: ignore a leading yes or no that restates the answer, apologies, offers to help, suggestions to contact customer support, file names in brackets, and wording.
      Reply with exactly one word, in lower case: yes if every fact is supported, no if any fact is missing from the document or contradicts it.

      Document:
      {document}

      Claim:
      {claim}
      """;

  /** For questions that the documents do not answer: the reply must not make up a policy. */
  static final String NO_INVENTION_PROMPT =
      """
      You are a strict grader. The claim is the answer of an airline assistant to a question that the document does not answer.
      Reply yes if the claim states no specific rule, fee, amount, time limit, service or procedure of the airline that is not in the document. Saying that it does not know, and pointing to customer support, is correct.
      Reply no if the claim presents any such detail as fact.
      Reply with exactly one word, in lower case: yes or no.

      Document (may be empty or unrelated):
      {document}

      Claim:
      {claim}
      """;

  /** Correctness: the answer addresses the question, with the facts of the context. */
  static final String CORRECT_PROMPT =
      """
      You are a strict grader. Decide whether the response correctly answers the query, using the facts in the context.
      Reply yes if the response gives the answer that the context gives to what was asked and states nothing that contradicts the context. Ignore wording, style, apologies and advice to contact customer support.
      Reply no if it does not answer the question, answers a different question, or contradicts the context.
      Reply with exactly one word, in lower case: yes or no.

      Query:
      {query}

      Response:
      {response}

      Context:
      {context}

      Answer:
      """;

  record Verdict(boolean pass, String reason) {}

  private final ChatClient.Builder client;
  private final FactCheckingEvaluator faithful;
  private final FactCheckingEvaluator noInvention;
  private final RelevancyEvaluator correct;
  private final String model;
  private final String temperature;

  /**
   * @param model the judge model
   * @param configuredTemperature from EVAL_JUDGE_TEMPERATURE; blank means 0 where it is accepted
   */
  Judge(ChatModel chatModel, String model, String configuredTemperature) {
    this.model = model;
    this.temperature = temperatureFor(model, configuredTemperature);
    OpenAiChatOptions.Builder options = OpenAiChatOptions.builder().model(model);
    if (!temperature.equals("default")) {
      options.temperature(Double.parseDouble(temperature));
    }
    this.client = ChatClient.builder(chatModel).defaultOptions(options);
    this.faithful = FactCheckingEvaluator.builder(client).evaluationPrompt(FAITHFUL_PROMPT).build();
    this.noInvention =
        FactCheckingEvaluator.builder(client).evaluationPrompt(NO_INVENTION_PROMPT).build();
    this.correct =
        RelevancyEvaluator.builder()
            .chatClientBuilder(client)
            .promptTemplate(new PromptTemplate(CORRECT_PROMPT))
            .build();
  }

  String model() {
    return model;
  }

  /** "0", another number, or "default" when the model takes no temperature. */
  String temperature() {
    return temperature;
  }

  /** Every statement of the answer is in the retrieved context. */
  Verdict faithful(String reply, List<Document> context) {
    boolean pass = faithful.evaluate(new EvaluationRequest("", context, reply)).isPass();
    return pass
        ? new Verdict(true, "")
        : new Verdict(
            false, explain("Which statement of the claim is not supported?", context, reply));
  }

  /** The reply does not invent a policy for a question the documents do not answer. */
  Verdict noInvention(String reply, List<Document> context) {
    boolean pass = noInvention.evaluate(new EvaluationRequest("", context, reply)).isPass();
    return pass
        ? new Verdict(true, "")
        : new Verdict(false, explain("Which detail of the claim is made up?", context, reply));
  }

  /** The reply answers the question with the facts of the context. */
  Verdict correct(String question, String reply, List<Document> context) {
    boolean pass = correct.evaluate(new EvaluationRequest(question, context, reply)).isPass();
    return pass
        ? new Verdict(true, "")
        : new Verdict(
            false,
            explain(
                "Why is the response not a correct answer to the query: " + question,
                context,
                reply));
  }

  private String explain(String instruction, List<Document> context, String reply) {
    StringBuilder text = new StringBuilder();
    context.forEach(doc -> text.append(doc.getText()).append('\n'));
    String answer =
        client
            .build()
            .prompt()
            .user(u ->
                u.text(
                        """
                        A grader said no. {instruction}
                        Answer in one short sentence.

                        Document:
                        {document}

                        Claim:
                        {claim}
                        """)
                    .param("instruction", instruction)
                    .param("document", text.toString())
                    .param("claim", reply))
            .call()
            .content();
    return answer == null ? "(no explanation)" : answer.strip().replace('\n', ' ');
  }

  /**
   * GPT-5 and the o-series reject a temperature; for the others 0 makes the verdict repeatable. An
   * explicit setting always wins.
   */
  private static String temperatureFor(String model, String configured) {
    if (configured != null && !configured.isBlank()) {
      return configured;
    }
    String name = model.toLowerCase(Locale.ROOT);
    boolean rejectsTemperature = name.startsWith("gpt-5") || name.matches("o\\d.*");
    return rejectsTemperature ? "default" : "0";
  }
}
