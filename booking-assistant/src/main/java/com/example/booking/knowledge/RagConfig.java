package com.example.booking.knowledge;

import com.example.booking.config.AppProperties;
import org.springframework.ai.chat.client.advisor.vectorstore.QuestionAnswerAdvisor;
import org.springframework.ai.chat.prompt.PromptTemplate;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.Resource;

@Configuration
class RagConfig {

  /**
   * Searches the vector store with the user's message and adds the best chunks to it. The template
   * is our own (prompts/rag.st) because the default one tells the model to refuse everything that
   * is not in the context, which would also block flight and booking questions that tools answer.
   */
  @Bean
  QuestionAnswerAdvisor questionAnswerAdvisor(
      VectorStore vectorStore,
      AppProperties properties,
      @Value("classpath:prompts/rag.st") Resource template) {
    SearchRequest search =
        SearchRequest.builder()
            .topK(properties.rag().topK())
            .similarityThreshold(properties.rag().similarityThreshold())
            .build();
    return QuestionAnswerAdvisor.builder(vectorStore)
        .searchRequest(search)
        .promptTemplate(new PromptTemplate(template))
        .build();
  }
}
