# Third-party notices

This is an independent demo project, not affiliated with any airline. It is not production software. The project's own code is under the [MIT licence](LICENSE). This file lists the third-party material that ships with it or that the repo pulls at run time. It was produced by hand from the package lock file, the Maven dependency tree and the container image names on 2026-12-14; check it again after you change a dependency.

## Fonts

Self-hosted in `frontend/public/fonts/`, under the SIL Open Font License 1.1. The licence texts are next to the font files.

| Font | Files | Copyright line | Licence text |
|---|---|---|---|
| Cormorant Garamond | `cormorant-garamond-500.woff2`, `cormorant-garamond-500-italic.woff2`, `cormorant-garamond-600.woff2` | Copyright 2015 the Cormorant Project Authors (github.com/CatharsisFonts/Cormorant) | `OFL-CormorantGaramond.txt` |
| Inter | `inter-400.woff2`, `inter-500.woff2`, `inter-600.woff2` | Copyright 2020 The Inter Project Authors (https://github.com/rsms/inter) | `OFL-Inter.txt` |

## Frontend runtime dependencies

These are the packages in `frontend/package-lock.json` that are not marked `"dev": true`: 87 packages (86 MIT, 1 ISC). They are what the built bundle can contain (React, React DOM, react-markdown and their dependencies).

| Package | Version | Licence |
|---|---|---|
| @types/debug | 4.1.13 | MIT |
| @types/estree | 1.0.11 | MIT |
| @types/estree-jsx | 1.0.5 | MIT |
| @types/hast | 3.0.5 | MIT |
| @types/mdast | 4.0.4 | MIT |
| @types/ms | 2.1.0 | MIT |
| @types/react | 19.3.3 | MIT |
| @types/unist | 2.0.11 | MIT |
| @types/unist | 3.0.3 | MIT |
| @ungap/structured-clone | 1.4.0 | ISC |
| bail | 2.0.2 | MIT |
| ccount | 2.0.1 | MIT |
| character-entities | 2.0.2 | MIT |
| character-entities-html4 | 2.1.0 | MIT |
| character-entities-legacy | 3.0.0 | MIT |
| character-reference-invalid | 2.0.1 | MIT |
| comma-separated-tokens | 2.0.3 | MIT |
| csstype | 3.2.4 | MIT |
| debug | 4.4.3 | MIT |
| decode-named-character-reference | 1.3.0 | MIT |
| dequal | 2.0.3 | MIT |
| devlop | 1.1.0 | MIT |
| estree-util-is-identifier-name | 3.0.0 | MIT |
| extend | 3.0.2 | MIT |
| hast-util-to-jsx-runtime | 2.3.7 | MIT |
| hast-util-whitespace | 3.0.0 | MIT |
| html-url-attributes | 3.0.1 | MIT |
| inline-style-parser | 0.2.9 | MIT |
| is-alphabetical | 2.0.1 | MIT |
| is-alphanumerical | 2.0.1 | MIT |
| is-decimal | 2.0.1 | MIT |
| is-hexadecimal | 2.0.1 | MIT |
| is-plain-obj | 4.1.0 | MIT |
| longest-streak | 3.1.0 | MIT |
| mdast-util-from-markdown | 2.1.0 | MIT |
| mdast-util-mdx-expression | 2.0.1 | MIT |
| mdast-util-mdx-jsx | 3.2.2 | MIT |
| mdast-util-mdxjs-esm | 2.0.1 | MIT |
| mdast-util-phrasing | 4.1.0 | MIT |
| mdast-util-to-hast | 13.2.2 | MIT |
| mdast-util-to-markdown | 2.2.6 | MIT |
| mdast-util-to-string | 4.0.0 | MIT |
| micromark | 4.0.3 | MIT |
| micromark-core-commonmark | 2.0.4 | MIT |
| micromark-factory-destination | 2.0.1 | MIT |
| micromark-factory-label | 2.0.1 | MIT |
| micromark-factory-space | 2.1.0 | MIT |
| micromark-factory-title | 2.0.1 | MIT |
| micromark-factory-whitespace | 2.0.1 | MIT |
| micromark-util-character | 2.1.1 | MIT |
| micromark-util-chunked | 2.0.1 | MIT |
| micromark-util-classify-character | 2.0.1 | MIT |
| micromark-util-combine-extensions | 2.0.1 | MIT |
| micromark-util-decode-numeric-character-reference | 2.0.2 | MIT |
| micromark-util-decode-string | 2.0.1 | MIT |
| micromark-util-edit-map | 1.0.0 | MIT |
| micromark-util-encode | 2.0.1 | MIT |
| micromark-util-html-tag-name | 2.0.1 | MIT |
| micromark-util-normalize-identifier | 2.0.1 | MIT |
| micromark-util-resolve-all | 2.0.1 | MIT |
| micromark-util-sanitize-uri | 2.0.1 | MIT |
| micromark-util-subtokenize | 2.1.0 | MIT |
| micromark-util-symbol | 2.0.1 | MIT |
| micromark-util-types | 2.0.3 | MIT |
| ms | 2.1.3 | MIT |
| parse-entities | 4.0.2 | MIT |
| property-information | 7.2.0 | MIT |
| react | 19.3.1 | MIT |
| react-dom | 19.3.1 | MIT |
| react-markdown | 10.1.0 | MIT |
| remark-parse | 11.0.0 | MIT |
| remark-rehype | 11.1.2 | MIT |
| scheduler | 0.28.0 | MIT |
| space-separated-tokens | 2.0.2 | MIT |
| stringify-entities | 4.0.5 | MIT |
| style-to-object | 2.0.2 | MIT |
| trim-lines | 3.0.1 | MIT |
| trough | 2.2.0 | MIT |
| unified | 11.0.5 | MIT |
| unist-util-is | 6.0.1 | MIT |
| unist-util-position | 5.0.0 | MIT |
| unist-util-stringify-position | 4.0.0 | MIT |
| unist-util-visit | 5.2.0 | MIT |
| unist-util-visit-parents | 6.1.0 | MIT |
| vfile | 6.0.3 | MIT |
| vfile-message | 4.0.4 | MIT |
| zwitch | 2.0.4 | MIT |

Dev-only tools (build, lint, test) are not shipped. The 234 dev-only packages are mostly MIT, plus Apache-2.0 (18), ISC (11), MPL-2.0 (12, mainly lightningcss, used at build time only), BSD-2-Clause (7), BSD-3-Clause (3), BlueOak-1.0.0 (3) and CC-BY-4.0 (1, the caniuse-lite browser data).

## Java runtime dependencies

The shipped jars of `booking-mcp-server` (148 libraries) and `booking-assistant` (199 libraries) contain 231 distinct libraries together (compile and runtime scope; test scope excluded). The list was generated with `org.codehaus.mojo:license-maven-plugin:2.10.1:add-third-party` from the command line; the plugin is not part of the build. Licences come from each library's POM. Where a library offers a choice of licences, the first one below is the one we take.

| Licence | Libraries | Notable packages |
|---|---|---|
| Apache-2.0 | 202 | Spring Boot 4.2.0 and Spring Framework 7.1.0, Spring AI 2.1.0 (all modules), Hibernate ORM 7.4 (MCP server), Flyway 12.11, Jackson 2.21 and 3.1, Apache Tomcat Embed 11.0, Netty 4.2, Micrometer 1.18, OpenTelemetry 1.68, HikariCP 7.1, openai-java 4.101, Reactor, Byte Buddy, SnakeYAML, Log4j API, Kotlin stdlib |
| MIT | 9 | MCP Java SDK 2.2.0 (3 jars), pgvector Java client 0.1.6, SLF4J 2.0 (2 jars), JTokkit, datasource-proxy, Checker Framework qualifiers |
| MIT-0 | 1 | reactive-streams |
| BSD-2-Clause / BSD-3-Clause | 6 | PostgreSQL JDBC driver 42.7 (BSD-2-Clause), commonmark, ANTLR 3 and 4 runtimes, StringTemplate 4, HdrHistogram (BSD-2-Clause or CC0) |
| Eclipse Distribution License 1.0 (BSD-3-Clause style) | 8 | Jakarta Activation, Jakarta XML Bind, Jakarta Persistence (EDL 1.0 or EPL-2.0), GlassFish JAXB runtime, Angus Activation |
| EPL-2.0 | 1 | AspectJ weaver |
| EPL-2.0 or GPL-2.0 with Classpath Exception (dual) | 2 | Jakarta Annotations, Jakarta Transactions |
| EPL-2.0 or LGPL-2.1 (dual) | 2 | Logback classic and core 1.6.6 |

Flags:

- Copyleft: nothing is under a copyleft licence only. The 4 libraries with a GPL or LGPL option (Logback, Jakarta Annotations, Jakarta Transactions) are dual-licensed and we use the EPL-2.0 option. The EPL-2.0 is a weak (file-level) copyleft; the libraries are used unmodified.
- Unknown: none. All 231 libraries declare a licence in their POM.
- The Spring Boot jars also include the project's own code (MIT).

## Container images

Compose and the Dockerfiles name these images. They are pulled at run time and are not redistributed by this repo.

| Image | Where | Main software and licence |
|---|---|---|
| `pgvector/pgvector:pg18` | `docker-compose.yml`, Testcontainers | PostgreSQL (PostgreSQL Licence) and pgvector (PostgreSQL Licence) |
| `dpage/pgadmin4:9.20.0` | `docker-compose.yml` | pgAdmin 4 (PostgreSQL Licence) |
| `grafana/otel-lgtm:0.43.0` | `docker-compose.yml` | Bundles the OpenTelemetry Collector and Prometheus (Apache-2.0) and Grafana, Loki, Tempo and Pyroscope (AGPL-3.0). The packaging repo is Apache-2.0. AGPL-3.0 applies to those components if you modify and offer them over a network; here they run unmodified, on loopback, for local use |
| `eclipse-temurin:21-jdk` (build stage) and `eclipse-temurin:21-jre` (runtime) | `booking-mcp-server/Dockerfile`, `booking-assistant/Dockerfile` | Eclipse Temurin build of OpenJDK (GPL-2.0 with Classpath Exception) on an Ubuntu base image (mixed open source licences) |
| `node:26.15.0-alpine` (build stage only) | `frontend/Dockerfile` | Node.js (MIT, with some bundled components under other permissive licences) on Alpine Linux (mixed open source licences) |
| `nginx:1.30.9-alpine` | `frontend/Dockerfile`, `frontend/nginx/test-rate-limit.sh` | nginx (BSD-2-Clause) on Alpine Linux |

## Brand, images and data

- "Oases Airlines" and the code "OX" are fictional. The OX code could be assigned to a real airline by IATA at any time; no real airline is meant or described.
- Airport codes and city names (DXB and others) are real public facts. All flights, prices, policies and people are fictional.
- No third-party logos or photos are included. The only image files in `frontend/` are `frontend/public/favicon.svg` and `frontend/src/landing/dunes.svg`, both original SVG drawings made for this project. There is no PNG, JPEG, WebP or GIF file in the repo.
