package com.example.booking.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Properties;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.YamlPropertiesFactoryBean;
import org.springframework.core.io.ClassPathResource;

/**
 * The timeout of the real OpenAI profile. The integration test shortens it to stay fast, so this
 * pins the value that ships: 30 s per call (the SDK default is 60 s), under nginx's read timeout.
 */
class OpenAiProfileConfigTest {

  @Test
  void theOpenAiProfileSetsA30SecondTimeoutAndOneRetry() {
    YamlPropertiesFactoryBean yaml = new YamlPropertiesFactoryBean();
    yaml.setResources(new ClassPathResource("application-openai.yml"));
    Properties properties = yaml.getObject();

    assertThat(properties.getProperty("spring.ai.openai.timeout")).isEqualTo("30s");
    assertThat(properties.getProperty("spring.ai.openai.max-retries")).isEqualTo("1");
  }
}
