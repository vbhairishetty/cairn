package app.cairn.extract.internal;

import app.cairn.documents.DocumentStore;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(ExtractProperties.class)
class ExtractConfiguration {

  /** The one {@link CellExtractor}: PDFBox runs only in its child process. */
  @Bean
  IsolatedTextExtractor isolatedTextExtractor(
      ExtractProperties properties, DocumentStore documents) {
    return new IsolatedTextExtractor(properties, documents.limits());
  }
}
