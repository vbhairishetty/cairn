package app.cairn.documents;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

class DocumentKindTest {

  @ParameterizedTest
  @EnumSource(DocumentKind.class)
  void everyKindIsFoundByItsCode(DocumentKind kind) {
    assertThat(DocumentKind.fromCode(kind.code())).contains(kind);
  }

  @ParameterizedTest
  @NullAndEmptySource
  @ValueSource(strings = {"SBC", "invoice", " sbc"})
  void unknownCodeIsEmpty(String code) {
    assertThat(DocumentKind.fromCode(code)).isEmpty();
  }
}
