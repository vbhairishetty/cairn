package app.cairn.web.internal.logging;

import static org.assertj.core.api.Assertions.assertThat;

import app.cairn.common.Money;
import app.cairn.common.SourceRef;
import java.io.IOException;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

class LogScrubberTest {

  private static final UUID CELL = UUID.fromString("00000000-0000-0000-0000-000000000001");
  private static final String LONG_TEXT = "Up to a 90-day supply (retail / mail order)";

  static Stream<Arguments> table() {
    return Stream.of(
        Arguments.of("plain amount", "paid $1,500.00 today", "paid [amount] today"),
        Arguments.of("whole dollars", "limit $2000 and $0", "limit [amount] and [amount]"),
        Arguments.of("dollar then space", "cost $ 12,700 total", "cost [amount] total"),
        Arguments.of("negative amount", "refund -$40.50 due", "refund [amount] due"),
        Arguments.of(
            "money record", "got " + Money.of("1500.00") + " from cell", "got [money] from cell"),
        Arguments.of(
            "document cell record", "src " + new SourceRef.DocumentCell(CELL), "src [source]"),
        Arguments.of(
            "user entered record",
            "src " + new SourceRef.UserEntered("premium", Instant.EPOCH) + " end",
            "src [source] end"),
        Arguments.of(
            "assumption record",
            "src " + new SourceRef.Assumption("fake label", "fake source") + " end",
            "src [source] end"),
        Arguments.of(
            "nested computed record",
            "src "
                + new SourceRef.Computed(
                    List.of(new SourceRef.Assumption("fake label", "fake source")))
                + " end",
            "src [source] end"),
        Arguments.of(
            "long double quoted text", "cell \"" + LONG_TEXT + "\" failed", "cell [text] failed"),
        Arguments.of(
            "long single quoted text", "cell '" + LONG_TEXT + "' failed", "cell [text] failed"),
        Arguments.of("short quoted text is kept", "state \"queued\" ok", "state \"queued\" ok"),
        Arguments.of(
            "apostrophes in prose are kept",
            "it isn't done and that doesn't matter, it's fine",
            "it isn't done and that doesn't matter, it's fine"),
        Arguments.of(
            "ids and codes are kept",
            "job done jobId=00000000-0000-0000-0000-000000000001 code=needs_ocr attempts=3",
            "job done jobId=00000000-0000-0000-0000-000000000001 code=needs_ocr attempts=3"),
        Arguments.of("empty text", "", ""),
        Arguments.of(
            "smart quoted long text",
            "cell \u201c" + LONG_TEXT + "\u201d failed",
            "cell [text] failed"),
        Arguments.of(
            "smart quoted short text is kept",
            "state \u201cqueued\u201d",
            "state \u201cqueued\u201d"),
        Arguments.of("fullwidth dollar sign", "paid \uFF041,500.00 now", "paid [amount] now"),
        Arguments.of("small dollar sign", "paid \uFE6912,700 now", "paid [amount] now"),
        // Known limits. These pass through and are why code must quote free text and never log it.
        Arguments.of(
            "unquoted text passes through",
            "cell " + LONG_TEXT + " failed",
            "cell " + LONG_TEXT + " failed"),
        Arguments.of("amount with USD suffix passes through", "paid 1500 USD", "paid 1500 USD"),
        Arguments.of("amount with EUR prefix passes through", "paid EUR 40.50", "paid EUR 40.50"),
        Arguments.of(
            "apostrophe inside single quotes passes through",
            "cell 'the plan's long document text here' failed",
            "cell 'the plan's long document text here' failed"));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("table")
  void scrubsValuesAndKeepsOrdinaryText(String name, String input, String expected) {
    assertThat(LogScrubber.scrub(input)).isEqualTo(expected);
  }

  @Test
  void nullStaysNull() {
    assertThat(LogScrubber.scrub(null)).isNull();
  }

  @Test
  void unbalancedRecordFormIsScrubbedToTheEnd() {
    assertThat(LogScrubber.scrub("src Money[amount=1500.00 and more")).isEqualTo("src [money]");
  }

  @Test
  void stackTraceKeepsClassesAndFramesButDropsMessages() throws IOException {
    Exception failure =
        new IllegalStateException(LONG_TEXT, new IllegalArgumentException("inner " + LONG_TEXT));

    StringBuilder out = new StringBuilder();
    new ScrubbingStackTracePrinter().printStackTrace(failure, out);

    assertThat(out.toString())
        .doesNotContain(LONG_TEXT)
        .doesNotContain("inner")
        .startsWith("java.lang.IllegalStateException\n")
        .contains("\tat app.cairn.web.internal.logging.LogScrubberTest")
        .contains("Caused by: java.lang.IllegalArgumentException\n");
  }

  @Test
  void stackTraceKeepsSuppressedExceptionsWithoutMessages() throws IOException {
    Exception failure = new IllegalStateException("top secret value");
    failure.addSuppressed(new IllegalArgumentException("suppressed secret value"));

    StringBuilder out = new StringBuilder();
    new ScrubbingStackTracePrinter().printStackTrace(failure, out);

    assertThat(out.toString())
        .doesNotContain("secret")
        .contains("Suppressed: java.lang.IllegalArgumentException");
  }
}
