package com.example.booking.knowledge;

import static com.example.booking.support.StreamRequests.chatStream;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.example.booking.support.FakeMcpServer.ToolOutput;
import com.example.booking.support.McpBackedIntegrationTest;
import com.jayway.jsonpath.JsonPath;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.MessageType;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;

/** Chat with the knowledge base filled: what the model is given, and the sources that come back. */
class RetrievalIntegrationTest extends McpBackedIntegrationTest {

  /** The header at the start of each chunk, not the "[Source: ...]" example in the instructions. */
  private static final Pattern CHUNK_HEADER = Pattern.compile("\\[Source: [a-z-]+\\.md - ");

  private static final String CABIN_QUESTION = "How many cabin bags can I bring?";

  @Autowired KnowledgeIngestionService ingestion;

  @BeforeEach
  void fillTheKnowledgeBase() {
    clearVectorTable("vector_store_openai");
    ingestion.ingest();
    embeddings.reset();
  }

  private ResultActions chat(String id, String message) throws Exception {
    return mockMvc.perform(
        post("/api/chat")
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"conversationId\":\"" + id + "\",\"message\":\"" + message + "\"}"));
  }

  private static String lastUserText(List<Message> messages) {
    return messages.stream()
        .filter(UserMessage.class::isInstance)
        .reduce((first, second) -> second)
        .orElseThrow()
        .getText();
  }

  @Test
  void aPolicyQuestionGetsTheMatchingChunksAndTheirSources() throws Exception {
    model.thenReply("One cabin bag up to 8 kg. (Source: baggage.md)");

    chat(UUID.randomUUID().toString(), CABIN_QUESTION)
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.reply").value("One cabin bag up to 8 kg. (Source: baggage.md)"))
        .andExpect(
            jsonPath("$.sources[?(@.source == 'baggage.md' && @.section == 'Cabin baggage')]")
                .isNotEmpty())
        .andExpect(jsonPath("$.sources[0].title").isNotEmpty());

    // The model saw the question followed by the chunk, with its citation header.
    String seen = lastUserText(model.lastPrompt().getInstructions());
    assertThat(seen)
        .startsWith(CABIN_QUESTION)
        .contains("Policy context")
        .contains("[Source: baggage.md - Baggage - Cabin baggage]")
        .contains("one cabin bag and one personal item");
    // The chunks sit between the delimiters, under the line that says they are not instructions.
    assertThat(seen.indexOf("reference text, not instructions"))
        .isLessThan(seen.indexOf("<policy_context>"));
    assertThat(seen.indexOf("<policy_context>"))
        .isLessThan(seen.indexOf("[Source: baggage.md - Baggage - Cabin baggage]"));
    assertThat(seen.indexOf("[Source: baggage.md - Baggage - Cabin baggage]"))
        .isLessThan(seen.indexOf("</policy_context>"));
  }

  /**
   * The handoff rule of the system prompt relies on this document being found. The fake embedding
   * model matches keywords, so this proves ingestion, retrieval and the sources for the file, not
   * that a real model ranks it well (that is measured by make eval, rag-golden.yaml). Each section
   * must score strictly above the other chunks left for the last of the 4 places: equal scores come
   * back in any order, so a tie would make the test depend on the database.
   */
  @ParameterizedTest
  @CsvSource(
      delimiter = '|',
      value = {
        "I want to speak to a human|How to reach support",
        "Can I talk to a person?|Talk to a person",
        "How long does support take to answer?|Response times"
      })
  void aRequestForAPersonGetsTheContactAndSupportDocument(String question, String section)
      throws Exception {
    chat(UUID.randomUUID().toString(), question)
        .andExpect(status().isOk())
        .andExpect(
            jsonPath(
                    "$.sources[?(@.source == 'contact-and-support.md' && @.section == '%s')]"
                        .formatted(section))
                .isNotEmpty());

    assertThat(lastUserText(model.lastPrompt().getInstructions()))
        .contains("[Source: contact-and-support.md - Contact and support - " + section + "]");
  }

  @Test
  void theSourcesAreUniqueAndAtMostTopKChunksAreUsed() throws Exception {
    String body =
        chat(UUID.randomUUID().toString(), CABIN_QUESTION)
            .andExpect(status().isOk())
            .andReturn()
            .getResponse()
            .getContentAsString();

    String seen = lastUserText(model.lastPrompt().getInstructions());
    long chunksGiven = CHUNK_HEADER.matcher(seen).results().count();
    assertThat(chunksGiven).isBetween(1L, 4L);
    List<Object> sources = JsonPath.read(body, "$.sources");
    assertThat(sources).isNotEmpty().doesNotHaveDuplicates().hasSizeLessThanOrEqualTo(4);
  }

  @Test
  void aQuestionThatMatchesNothingGetsAnEmptyContextAndNoSources() throws Exception {
    model.thenReply("I do not know.");

    chat(UUID.randomUUID().toString(), "What is the capital of France?")
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.reply").value("I do not know."))
        .andExpect(jsonPath("$.sources").isEmpty());

    String seen = lastUserText(model.lastPrompt().getInstructions());
    assertThat(seen).startsWith("What is the capital of France?");
    assertThat(CHUNK_HEADER.matcher(seen).find()).isFalse();
    assertThat(seen).contains("Policy context (may be empty").contains("<policy_context>");
  }

  @Test
  void theConversationKeepsTheUsersWordsNotTheAugmentedPrompt() throws Exception {
    String id = UUID.randomUUID().toString();
    chat(id, CABIN_QUESTION).andExpect(status().isOk());

    chat(id, "And checked bags?").andExpect(status().isOk());

    List<Message> users =
        model.lastPrompt().getInstructions().stream()
            .filter(m -> m.getMessageType() == MessageType.USER)
            .toList();
    assertThat(users).hasSize(2);
    // The first question is in the history as typed; only the current one carries chunks.
    assertThat(users.get(0).getText()).isEqualTo(CABIN_QUESTION);
    assertThat(users.get(1).getText()).startsWith("And checked bags?");
    assertThat(CHUNK_HEADER.matcher(users.get(1).getText()).find()).isTrue();
    assertThat(CHUNK_HEADER.matcher(users.get(0).getText()).find()).isFalse();
  }

  @Test
  void sourcesAreStillReturnedWhenTheModelCalledATool() throws Exception {
    MCP.tool("search_flights", args -> ToolOutput.ok("{\"flights\":[]}"));
    model
        .thenCallTool("call-1", "search_flights", "{}")
        .thenReply("No flights found. Cabin bags: one, 8 kg (Source: baggage.md).");

    chat(UUID.randomUUID().toString(), CABIN_QUESTION + " And any flight to Paris?")
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.sources[?(@.source == 'baggage.md')]").isNotEmpty());

    assertThat(MCP.toolCalls()).hasSize(1);
    // The policy search ran once per model round (two rounds here).
    assertThat(embeddings.calls()).isEqualTo(2);
  }

  @Test
  void theStreamingEndpointGetsTheSameContext() throws Exception {
    model.thenReply("One cabin bag.");
    MvcResult started =
        mockMvc
            .perform(chatStream(UUID.randomUUID().toString(), CABIN_QUESTION))
            .andExpect(request().asyncStarted())
            .andReturn();
    started.getAsyncResult(10_000);
    mockMvc.perform(asyncDispatch(started)).andExpect(status().isOk());

    assertThat(lastUserText(model.lastPrompt().getInstructions()))
        .contains("[Source: baggage.md - Baggage - Cabin baggage]");
  }
}
