package app.cairn.normalize.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class CostSharingParserImportsTest {

  private static final Path SOURCES = Path.of("src/main/java/app/cairn/normalize/internal");

  private static String source(String file) throws IOException {
    return Files.readString(SOURCES.resolve(file));
  }

  private static List<String> imports(String file) throws IOException {
    return source(file).lines().filter(line -> line.startsWith("import ")).toList();
  }

  @ParameterizedTest(name = "{0}")
  @ValueSource(strings = {"CostSharingParser.java", "ParsedCostRule.java", "UnparsedReason.java"})
  void importsNoRegexNoLoggerAndNoSpring(String file) throws IOException {
    List<String> imports = imports(file);

    assertThat(imports)
        .noneMatch(line -> line.contains("java.util.regex"))
        .noneMatch(line -> line.contains("org.slf4j"))
        .noneMatch(line -> line.contains("java.util.logging"))
        .noneMatch(line -> line.contains("java.lang.System.Logger"))
        .noneMatch(line -> line.contains("org.apache.logging"))
        .noneMatch(line -> line.contains("org.apache.commons.logging"))
        .noneMatch(line -> line.contains("org.springframework"));
  }

  @ParameterizedTest(name = "{0}")
  @ValueSource(strings = {"CostSharingParser.java", "ParsedCostRule.java", "UnparsedReason.java"})
  void usesNoRegexOrLoggingByFullNameOrThroughStringMethods(String file) throws IOException {
    String source = source(file);

    assertThat(source)
        .doesNotContain("java.util.regex")
        .doesNotContain("Pattern")
        .doesNotContain(".matches(")
        .doesNotContain(".replaceAll(")
        .doesNotContain(".replaceFirst(")
        .doesNotContain(".split(")
        .doesNotContain("Logger")
        .doesNotContain("System.out")
        .doesNotContain("System.err")
        .doesNotContain("printStackTrace");
  }

  // The parser reports outcomes as values; its only exception is the null check's fixed message.
  @Test
  void parserCreatesNoExceptionThatCouldCarryCellText() throws IOException {
    String source = source("CostSharingParser.java");

    assertThat(source).doesNotContain("throw ");
    assertThat(source).contains("Objects.requireNonNull(cellText, \"cellText must not be null\")");
  }
}
