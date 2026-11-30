package app.cairn.documents;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistrar;

/** Gives each upload test context its own empty data directory and a helper to inspect it. */
@TestConfiguration(proxyBeanMethods = false)
public class DocumentsTestConfiguration {

  private final Path dataDir;

  public DocumentsTestConfiguration() {
    try {
      dataDir = Files.createTempDirectory("cairn-upload-test-");
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  @Bean
  DynamicPropertyRegistrar uploadDataDirectory() {
    return registry -> registry.add("cairn.documents.data-dir", dataDir::toString);
  }

  @Bean
  UploadTestData uploadTestData(JdbcClient jdbc) {
    return new UploadTestData(jdbc, dataDir);
  }
}
