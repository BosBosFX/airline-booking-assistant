package com.example.booking.support;

import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * The end-to-end base class: {@link RealMcpServerSupport} with the assistant connected straight to
 * the real server and the container.
 */
public abstract class RealMcpServerTestBase extends RealMcpServerSupport {

  @DynamicPropertySource
  static void realStack(DynamicPropertyRegistry registry) {
    RealStack.register(registry);
  }
}
