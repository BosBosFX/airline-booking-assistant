---
name: spring-conventions
description: House rules for Spring Boot 4.2 / Java 21 code in this repo - package layout, DTOs, errors, config, logging. Use when writing or reviewing any Java code here.
---
# Spring conventions

**Layout (package by feature):** `com.example.booking.<feature>` contains `XController`, `XService`, `XRepository`, records. Shared items (`error`, `config`, `logging`) are separate small packages.

**Do**
- Use constructor injection, with fields `private final`. Use `@ConfigurationProperties` records for config groups.
- Use records for DTOs and Jakarta Validation (`@NotBlank`, `@Email`, `@Future`) on request records with `@Valid`.
- Data access: Spring Data JDBC or JdbcClient, whichever the architecture doc fixes. Keep SQL readable.
- Errors: throw domain exceptions (`BookingNotFoundException`). A single `@RestControllerAdvice` maps them to `ProblemDetail` (type, title, status, detail, plus `code` as a property).
- Use `@Transactional` on service methods that write.
- Inject `java.time.Clock` instead of calling `now()` directly, so expiry is testable.
- Logging: SLF4J, parameterised messages. A correlation id filter puts `correlationId` in MDC and echoes `X-Correlation-Id`. Use structured logging (`logging.structured.format.console=ecs` or `logstash`).

**Don't**
- Lombok, MapStruct, an interface with a single implementation, field injection, business logic in controllers or tools.
- Catch-all `catch (Exception e)` without rethrowing a domain error.
- Log emails, names, tokens or API keys.

**Boot 4 notes:** starters are modular (`spring-boot-starter-webmvc`, `spring-boot-starter-flyway`, `spring-boot-starter-webmvc-test`). Jackson 3 packages are `tools.jackson.*`. Check the docs instead of relying on Boot 3 habits.
