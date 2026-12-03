package app.cairn.extract.internal;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayInputStream;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Criterion 15. T-019 deletes this test with the placeholder. */
class UnavailableCellExtractorTest {

  @Test
  void everyCallFailsWithAFixedMessage() {
    UUID documentId = UUID.randomUUID();

    assertThatThrownBy(() ->
            new UnavailableCellExtractor()
                .extract(documentId, new ByteArrayInputStream(new byte[] {1})))
        .isInstanceOf(ExtractionException.class)
        .hasMessage("no cell extractor is installed")
        .hasNoCause();
  }
}
