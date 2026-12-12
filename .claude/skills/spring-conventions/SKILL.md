---
name: spring-conventions
description: House rules for Spring Boot 4.2 / Java 21 code in this repo - package layout, DTOs, errors, config, logging. Use when writing or reviewing any Java code here.
---
# Spring conventions

**Layout (package by feature):** `com.example.booking.<feature>` contains its service, MCP tools or controller, JPA entities, package-private Spring Data repositories and records. A feature uses another feature only through its public service (see ADR 0008). Shared items (`error`, `config`, `logging`) are separate small packages.

**Do**
- Use constructor injection, with fields `private final`. Use `@ConfigurationProperties` records for config groups.
- Use records for DTOs and Jakarta Validation (`@NotBlank`, `@Email`, `@Future`) on request records with `@Valid`.
- Data access: Spring Data JPA (ADR 0008). Entities stay inside the service layer; services return records. Native SQL only where JPQL cannot express the query.
- Errors: the server throws `BookingException` with an `ErrorCode`, and `ToolExecutor` turns it into the model-readable `{"error":{"code","message"}}`. In the assistant a single `@RestControllerAdvice` maps failures to `ProblemDetail` (title, status, detail, plus `code` and `correlationId` as properties; `type` is left out when it would be `about:blank`). 404 is `NOT_FOUND`; 405 and 415 stay `VALIDATION_ERROR`.
- Services are `@Transactional(readOnly = true)` at class level; methods that write or take a row lock add `@Transactional`.
- Inject `java.time.Clock` instead of calling `now()` directly, so expiry is testable. The server's clock ticks at 1 microsecond because `timestamptz` keeps microseconds.
- Logging: SLF4J, parameterised messages. A correlation id filter puts `correlationId` in MDC and echoes `X-Correlation-Id`. Use structured logging (`logging.structured.format.console=ecs` or `logstash`).

**Don't**
- Lombok, MapStruct, an interface with a single implementation (Spring Data repository interfaces are the exception), field injection, business logic in controllers or tools.
- Catch-all `catch (Exception e)` without rethrowing a domain error.
- Log emails, names, tokens or API keys.

**Boot 4 notes:** starters are modular (`spring-boot-starter-webmvc`, `spring-boot-starter-flyway`, `spring-boot-starter-webmvc-test`). Jackson 3 packages are `tools.jackson.*`. Check the docs instead of relying on Boot 3 habits.
