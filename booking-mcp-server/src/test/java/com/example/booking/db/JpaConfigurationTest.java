package com.example.booking.db;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.booking.support.PostgresIntegrationTest;
import jakarta.persistence.EntityManagerFactory;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.core.env.Environment;
import org.springframework.orm.jpa.support.OpenEntityManagerInViewInterceptor;

/**
 * The JPA settings that ADR 0008 depends on. They are one-line properties, and a change in any of
 * them is silent: the schema would be altered by Hibernate, lazy loading would leak into the web
 * layer, or emails and names would appear in the logs.
 */
@SpringBootTest
class JpaConfigurationTest extends PostgresIntegrationTest {

  @Autowired EntityManagerFactory entityManagerFactory;
  @Autowired ApplicationContext context;
  @Autowired Environment environment;

  @Test
  void hibernateNeverChangesTheSchemaBecauseFlywayOwnsIt() {
    assertThat(environment.getProperty("spring.jpa.hibernate.ddl-auto")).isEqualTo("none");
    // Boot passes "none" by passing nothing, so any schema action here would be a create or update.
    assertThat(entityManagerFactory.getProperties())
        .doesNotContainKeys(
            "hibernate.hbm2ddl.auto", "jakarta.persistence.schema-generation.database.action");
  }

  @Test
  void entitiesCannotBeLazyLoadedInTheWebLayerBecauseOpenInViewIsOff() {
    assertThat(context.getBeanNamesForType(OpenEntityManagerInViewInterceptor.class)).isEmpty();
  }

  @Test
  void sqlAndBindParametersAreNotLoggedBecauseTheyContainEmailsAndNames() {
    assertThat(entityManagerFactory.getProperties().get("hibernate.show_sql"))
        .isIn(null, false, "false");
    assertThat(LoggerFactory.getLogger("org.hibernate.SQL").isDebugEnabled()).isFalse();
    assertThat(LoggerFactory.getLogger("org.hibernate.orm.jdbc.bind").isTraceEnabled()).isFalse();
  }
}
