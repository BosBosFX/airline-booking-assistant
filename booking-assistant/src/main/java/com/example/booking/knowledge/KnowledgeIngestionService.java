package com.example.booking.knowledge;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.document.Document;
import org.springframework.ai.reader.markdown.MarkdownDocumentReader;
import org.springframework.ai.reader.markdown.config.MarkdownDocumentReaderConfig;
import org.springframework.ai.transformer.splitter.TokenTextSplitter;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.ai.vectorstore.filter.FilterExpressionBuilder;
import org.springframework.ai.vectorstore.pgvector.autoconfigure.PgVectorStoreProperties;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.ResourcePatternResolver;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Turns the markdown files in {@code classpath:knowledge/} into chunks in the vector store: read,
 * split, label with the source, delete the old chunks of the same file, embed and store.
 */
@Service
public class KnowledgeIngestionService {

  private static final Logger log = LoggerFactory.getLogger(KnowledgeIngestionService.class);

  private static final String PATTERN = "classpath:knowledge/*.md";
  private static final Pattern H1 = Pattern.compile("^# (.+)$", Pattern.MULTILINE);
  private static final Pattern SQL_NAME = Pattern.compile("[A-Za-z0-9_]{1,64}");

  private final VectorStore vectorStore;
  private final ResourcePatternResolver resources;
  private final JdbcClient jdbc;
  private final String schemaName;
  private final String tableName;

  /** Sections are short, so most are kept whole; the splitter only cuts the long ones. */
  private final TokenTextSplitter splitter =
      TokenTextSplitter.builder().withChunkSize(600).withChunkOverlap(40).build();

  KnowledgeIngestionService(
      VectorStore vectorStore,
      ResourcePatternResolver resources,
      JdbcClient jdbc,
      PgVectorStoreProperties vectorProperties) {
    this.vectorStore = vectorStore;
    this.resources = resources;
    this.jdbc = jdbc;
    // The same settings the vector store itself uses, so the two cannot disagree. The names go into
    // a SQL string below, so they are checked here (the store checks them too).
    this.schemaName = checkedName(vectorProperties.getSchemaName());
    this.tableName = checkedName(vectorProperties.getTableName());
  }

  /**
   * Replaces the chunks of every knowledge file. One transaction, so if embedding fails half way
   * (provider down) the deletes are rolled back and the old chunks stay usable.
   */
  @Transactional
  public IngestResponse ingest() {
    List<Resource> files = knowledgeFiles();
    int chunkCount = 0;
    for (Resource file : files) {
      List<Document> chunks = chunks(file);
      // Delete first, so re-running never duplicates and a section removed from a file is gone.
      vectorStore.delete(new FilterExpressionBuilder().eq("source", file.getFilename()).build());
      vectorStore.add(chunks);
      chunkCount += chunks.size();
    }
    log.info(
        "knowledge ingested documents={} chunks={} table={}", files.size(), chunkCount, tableName);
    return new IngestResponse(files.size(), chunkCount, tableName);
  }

  /** True when the vector table has no rows; start-up ingestion only runs then. */
  public boolean isEmpty() {
    return jdbc.sql("SELECT NOT EXISTS (SELECT 1 FROM " + schemaName + "." + tableName + ")")
        .query(Boolean.class)
        .single();
  }

  /**
   * One file as chunks. Each chunk's text starts with {@code [Source: file - Title - Section]}, so
   * the model sees where a chunk comes from and may mention it. The citation the caller relies on
   * is the {@code sources} field of the response, which is built from the chunk metadata.
   */
  List<Document> chunks(Resource file) {
    String source = file.getFilename();
    String title = documentTitle(file, source);
    // The reader makes one Document per heading; its "title" metadata is that heading's text.
    List<Document> sections =
        new MarkdownDocumentReader(file, MarkdownDocumentReaderConfig.defaultConfig()).get();
    return splitter.apply(sections).stream()
        .map(piece -> {
          String section = sectionName(piece, title);
          String header = "[Source: %s - %s - %s]".formatted(source, title, section);
          return Document.builder()
              .text(header + "\n" + piece.getText())
              .metadata(Map.of("source", source, "title", title, "section", section))
              .build();
        })
        .toList();
  }

  private List<Resource> knowledgeFiles() {
    try {
      return Arrays.stream(resources.getResources(PATTERN))
          .sorted(Comparator.comparing(Resource::getFilename))
          .toList();
    } catch (IOException e) {
      throw new IllegalStateException("Cannot list the knowledge files", e);
    }
  }

  /** The reader gives no Document for a heading without text, so the H1 is read from the file. */
  private static String documentTitle(Resource file, String fallback) {
    try {
      Matcher h1 = H1.matcher(file.getContentAsString(StandardCharsets.UTF_8));
      return h1.find() ? h1.group(1).trim() : fallback;
    } catch (IOException e) {
      throw new IllegalStateException("Cannot read " + fallback, e);
    }
  }

  private static String sectionName(Document piece, String title) {
    // Text under the H1 itself has no section of its own.
    if ("header_1".equals(piece.getMetadata().get("category"))) {
      return "Overview";
    }
    return String.valueOf(piece.getMetadata().getOrDefault("title", title));
  }

  private static String checkedName(String name) {
    if (!SQL_NAME.matcher(name).matches()) {
      throw new IllegalStateException("Not a plain schema or table name: " + name);
    }
    return name;
  }
}
