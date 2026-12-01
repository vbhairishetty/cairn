package app.cairn.documents;

import app.cairn.documents.internal.DocumentsProperties;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.simple.JdbcClient;

/** The {@link UploadTestData} helper for the data directory the context was started with. */
@TestConfiguration(proxyBeanMethods = false)
public class UploadTestDataConfiguration {

  /** A new empty folder for one test context's uploads. */
  public static Path newDataDirectory() {
    try {
      return Files.createTempDirectory("cairn-upload-test-");
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  @Bean
  UploadTestData uploadTestData(JdbcClient jdbc, DocumentsProperties properties) {
    return new UploadTestData(jdbc, properties.dataDir());
  }
}
