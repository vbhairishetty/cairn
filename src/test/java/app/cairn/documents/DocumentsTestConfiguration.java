package app.cairn.documents;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistrar;

/**
 * Gives a mock-web upload test context its own empty data directory and a helper to inspect it. A
 * test with a real server needs the directory before the server is built, so it registers one with
 * {@code @DynamicPropertySource} and imports {@link UploadTestDataConfiguration} instead.
 */
@TestConfiguration(proxyBeanMethods = false)
@Import(UploadTestDataConfiguration.class)
public class DocumentsTestConfiguration {

  @Bean
  DynamicPropertyRegistrar uploadDataDirectory() {
    String dataDir = UploadTestDataConfiguration.newDataDirectory().toString();
    return registry -> registry.add("cairn.documents.data-dir", () -> dataDir);
  }
}
