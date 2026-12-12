package com.example.booking.chat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.example.booking.knowledge.KnowledgeIngestionService;
import com.example.booking.support.FakeMcpServer.ToolOutput;
import com.example.booking.support.McpBackedIntegrationTest;
import com.jayway.jsonpath.JsonPath;
import com.openai.errors.OpenAIIoException;
import java.util.List;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;

/** The {@code sources} event of GET /api/chat/stream, with the knowledge base filled. */
class ChatStreamSourcesIntegrationTest extends McpBackedIntegrationTest {

  private static final String CABIN_QUESTION = "How many cabin bags can I bring?";
  private static final Pattern SOURCES_EVENT = Pattern.compile("event:sources\ndata: (.*)\n\n");

  @Autowired KnowledgeIngestionService ingestion;

  @BeforeEach
  void fillTheKnowledgeBase() {
    clearVectorTable("vector_store_openai");
    ingestion.ingest();
    embeddings.reset();
  }

  private String stream(String conversationId, String message) throws Exception {
    MvcResult started =
        mockMvc
            .perform(
                get("/api/chat/stream")
                    .queryParam("conversationId", conversationId)
                    .queryParam("message", message)
                    .accept(MediaType.TEXT_EVENT_STREAM))
            .andExpect(request().asyncStarted())
            .andReturn();
    started.getAsyncResult(10_000);
    return mockMvc
        .perform(asyncDispatch(started))
        .andExpect(status().isOk())
        .andReturn()
        .getResponse()
        .getContentAsString();
  }

  private static String sourcesJson(String events) {
    Matcher matcher = SOURCES_EVENT.matcher(events);
    assertThat(matcher.find()).as("a sources event in:\n" + events).isTrue();
    String json = matcher.group(1);
    assertThat(matcher.find()).as("only one sources event").isFalse();
    return json;
  }

  @Test
  void retrievedChunksArriveAsASourcesEventBetweenTheLastTokenAndDone() throws Exception {
    model.thenReply("One cabin bag up to 8 kg.");

    String events = stream(UUID.randomUUID().toString(), CABIN_QUESTION);

    int lastToken = events.lastIndexOf("event:token");
    int sources = events.indexOf("event:sources");
    int done = events.indexOf("event:done");
    assertThat(lastToken).isPositive().isLessThan(sources);
    assertThat(sources).isLessThan(done);
    List<String> files = JsonPath.read(sourcesJson(events), "$[*].source");
    assertThat(files).contains("baggage.md");
    assertThat(JsonPath.<String>read(sourcesJson(events), "$[0].title")).isNotEmpty();
  }

  @Test
  void theSourcesEventHasTheSameEntriesAsThePostResponse() throws Exception {
    model.thenReply("One cabin bag.");
    String streamed = sourcesJson(stream(UUID.randomUUID().toString(), CABIN_QUESTION));

    model.thenReply("One cabin bag.");
    String body =
        mockMvc
            .perform(
                post("/api/chat")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(
                        "{\"conversationId\":\"%s\",\"message\":\"%s\"}"
                            .formatted(UUID.randomUUID(), CABIN_QUESTION)))
            .andExpect(status().isOk())
            .andReturn()
            .getResponse()
            .getContentAsString();

    Object posted = JsonPath.read(body, "$.sources");
    assertThat((Object) JsonPath.read(streamed, "$")).isEqualTo(posted);
    List<Object> entries = JsonPath.read(streamed, "$");
    assertThat(entries).isNotEmpty().doesNotHaveDuplicates();
  }

  @Test
  void aQuestionThatMatchesNothingGetsAnEmptyArray() throws Exception {
    model.thenReply("I do not know.");

    String events = stream(UUID.randomUUID().toString(), "What is the capital of France?");

    assertThat(events).contains("event:sources\ndata: []\n\n");
    assertThat(events.indexOf("event:sources")).isLessThan(events.indexOf("event:done"));
  }

  @Test
  void theSourcesAreStillThereAfterAToolLoop() throws Exception {
    MCP.tool("search_flights", args -> ToolOutput.ok("{\"flights\":[]}"));
    model
        .thenCallTool("call-1", "search_flights", "{}")
        .thenReply("No flights found. Cabin bags: one, 8 kg.");

    String events =
        stream(UUID.randomUUID().toString(), CABIN_QUESTION + " And any flight to Paris?");

    List<String> files = JsonPath.read(sourcesJson(events), "$[*].source");
    assertThat(files).contains("baggage.md");
    assertThat(events.indexOf("event:sources")).isLessThan(events.indexOf("event:done"));
    assertThat(events.lastIndexOf("event:token")).isLessThan(events.indexOf("event:sources"));
    assertThat(MCP.toolCalls()).hasSize(1);
  }

  @Test
  void aFailedStreamHasAnErrorEventAndNoSourcesEvent() throws Exception {
    model.thenFail(new OpenAIIoException("timeout"));

    String events = stream(UUID.randomUUID().toString(), CABIN_QUESTION);

    assertThat(events)
        .contains("event:error")
        .doesNotContain("event:sources")
        .doesNotContain("event:done");
  }
}
