package app.cairn.documents.internal;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(DocumentsProperties.class)
class DocumentsConfiguration {

  @Bean
  LocalFileStore documentFileStore(DocumentsProperties properties) {
    return new LocalFileStore(properties.dataDir());
  }

  @Bean
  PdfInspector pdfInspector(DocumentsProperties properties) {
    return new PdfInspector(
        properties.maxPages(),
        properties.parseTimeout(),
        properties.maxLiveParses(),
        properties.parseSlotWait(),
        properties.dataDir());
  }
}
