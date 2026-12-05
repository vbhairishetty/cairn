package app.cairn.normalize.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import app.cairn.common.Money;
import app.cairn.normalize.internal.ParsedCostRule.Coinsurance;
import app.cairn.normalize.internal.ParsedCostRule.Copay;
import app.cairn.normalize.internal.ParsedCostRule.CopayPlusCoinsurance;
import app.cairn.normalize.internal.ParsedCostRule.Free;
import app.cairn.normalize.internal.ParsedCostRule.NotCovered;
import app.cairn.normalize.internal.ParsedCostRule.Unparsed;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.SplittableRandom;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

class CostSharingParserProperties {

  private static final long SEED = 26_026L;
  private static final int CASES = 1_000;
  private static final Duration LIMIT = Duration.ofSeconds(1);
  // The text is left out of the name: it can hold control characters; seed and case rebuild it.
  private static final String NAME = "seed " + SEED + " case {0}, exempt={2}";
  private static final String WRAPPED_NAME = "seed " + SEED + " case {0}: \"{1}\", exempt={3}";

  static Stream<Arguments> cellTexts() {
    SplittableRandom random = new SplittableRandom(SEED);
    return IntStream.range(0, CASES)
        .mapToObj(i -> Arguments.of(i, CellTextGenerator.next(random), random.nextBoolean()));
  }

  static Stream<Arguments> wrappedPhrases() {
    SplittableRandom random = new SplittableRandom(SEED);
    return IntStream.range(0, CASES)
        .mapToObj(i -> {
          String phrase = CellTextGenerator.validPhrase(random);
          return Arguments.of(
              i, phrase, CellTextGenerator.wrap(random, phrase), random.nextBoolean());
        });
  }

  static Stream<Arguments> pathologicalInputs() {
    return Stream.of(
        Arguments.of("2,000 dollar signs", "$".repeat(2_000)),
        Arguments.of("2,000 nines", "9".repeat(2_000)),
        Arguments.of("2,000 spaces", " ".repeat(2_000)),
        Arguments.of("dollar then 1,1,1 to 2,000", "$" + "1,".repeat(999) + "1"),
        Arguments.of("2,000 percent signs", "%".repeat(2_000)),
        Arguments.of("400 copay", "copay ".repeat(400)),
        Arguments.of("400 after deductible", "after deductible ".repeat(400)),
        Arguments.of("400 slashes", "/".repeat(400)),
        Arguments.of("500 dollar signs", "$".repeat(500)),
        Arguments.of("dollar then 499 nines", "$" + "9".repeat(499)),
        Arguments.of("499 nines then percent", "9".repeat(499) + "%"),
        Arguments.of("500 spaces", " ".repeat(500)),
        Arguments.of("dollar then 1,1,1 to 500", "$" + "1,".repeat(249) + "1"),
        Arguments.of("500 percent signs", "%".repeat(500)),
        Arguments.of("83 copay", "copay ".repeat(83)),
        Arguments.of("29 after deductible", "after deductible ".repeat(29)),
        Arguments.of("500 slashes", "/".repeat(500)),
        Arguments.of("50 semicolon clauses", ";No charge".repeat(50)),
        Arguments.of("500 periods", ".".repeat(500)),
        Arguments.of("dollar then 1.1.1 to 500", "$" + "1.".repeat(249) + "1"));
  }

  private static ParsedCostRule parseWithinLimit(String text, boolean exempt) {
    return assertTimeoutPreemptively(LIMIT, () -> CostSharingParser.parse(text, exempt));
  }

  private static List<Money> copays(ParsedCostRule rule) {
    return switch (rule) {
      case Copay c -> List.of(c.copay());
      case CopayPlusCoinsurance c -> List.of(c.copay());
      case Free f -> List.of();
      case Coinsurance c -> List.of();
      case NotCovered n -> List.of();
      case Unparsed u -> List.of();
    };
  }

  private static List<BigDecimal> rates(ParsedCostRule rule) {
    return switch (rule) {
      case Coinsurance c -> List.of(c.coinsuranceRate());
      case CopayPlusCoinsurance c -> List.of(c.coinsuranceRate());
      case Free f -> List.of();
      case Copay c -> List.of();
      case NotCovered n -> List.of();
      case Unparsed u -> List.of();
    };
  }

  private static List<UnparsedReason> reasons(ParsedCostRule rule) {
    // Arrays.asList keeps a null reason visible to the assertion.
    return rule instanceof Unparsed u ? Arrays.asList(u.reason()) : List.of();
  }

  @ParameterizedTest(name = NAME)
  @MethodSource("cellTexts")
  void parsingNeverThrowsAndIsDeterministic(int caseIndex, String text, boolean exempt) {
    ParsedCostRule first = parseWithinLimit(text, exempt);

    ParsedCostRule second = parseWithinLimit(text, exempt);

    assertThat(first).isNotNull().isEqualTo(second);
  }

  @ParameterizedTest(name = NAME)
  @MethodSource("cellTexts")
  void copaysAreNonNegativeWithScaleTwo(int caseIndex, String text, boolean exempt) {
    ParsedCostRule result = parseWithinLimit(text, exempt);

    assertThat(copays(result))
        .allSatisfy(copay -> {
          assertThat(copay.isNegative()).isFalse();
          assertThat(copay.amount().scale()).isEqualTo(2);
        });
  }

  @ParameterizedTest(name = NAME)
  @MethodSource("cellTexts")
  void ratesAreBetweenZeroAndOneWithScaleFour(int caseIndex, String text, boolean exempt) {
    ParsedCostRule result = parseWithinLimit(text, exempt);

    assertThat(rates(result))
        .allSatisfy(rate -> {
          assertThat(rate).isBetween(BigDecimal.ZERO, BigDecimal.ONE);
          assertThat(rate.scale()).isEqualTo(4);
        });
  }

  @ParameterizedTest(name = NAME)
  @MethodSource("cellTexts")
  void anUnparsedReasonIsNeverNull(int caseIndex, String text, boolean exempt) {
    ParsedCostRule result = parseWithinLimit(text, exempt);

    assertThat(reasons(result)).doesNotContainNull();
  }

  @ParameterizedTest(name = WRAPPED_NAME)
  @MethodSource("wrappedPhrases")
  void whitespaceAndATrailingPeriodDoNotChangeTheResult(
      int caseIndex, String phrase, String wrapped, boolean exempt) {
    ParsedCostRule bare = parseWithinLimit(phrase, exempt);

    ParsedCostRule result = parseWithinLimit(wrapped, exempt);

    assertThat(bare).isNotInstanceOf(Unparsed.class);
    assertThat(result).isEqualTo(bare);
  }

  @ParameterizedTest(name = "[{index}] {0}")
  @MethodSource("pathologicalInputs")
  void pathologicalInputIsAnUnknownPhraseWithinOneSecond(String label, String text) {
    ParsedCostRule result = parseWithinLimit(text, false);

    assertThat(result).isEqualTo(new Unparsed(UnparsedReason.UNKNOWN_PHRASE));
  }
}
