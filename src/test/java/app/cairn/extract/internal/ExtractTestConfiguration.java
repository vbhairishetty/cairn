package app.cairn.extract.internal;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Replaces the placeholder extractor with a scripted one and adds a recording listener. */
@TestConfiguration(proxyBeanMethods = false)
public class ExtractTestConfiguration {

  @Bean
  @Primary
  ScriptedCellExtractor scriptedCellExtractor() {
    return new ScriptedCellExtractor();
  }

  @Bean
  CellsExtractedProbe cellsExtractedProbe(JdbcClient jdbc) {
    return new CellsExtractedProbe(jdbc);
  }
}
