package app.cairn.validate;

import static app.cairn.validate.PlanFixtures.ABOVE_MAX_AMOUNT;
import static app.cairn.validate.PlanFixtures.CELL;
import static app.cairn.validate.PlanFixtures.MAX_AMOUNT;
import static app.cairn.validate.PlanFixtures.NEGATIVE_AMOUNT;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import app.cairn.common.CoverageScenario;
import app.cairn.common.Money;
import java.util.function.Function;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

class CoverageExampleTest {

  private static final Money ZERO = Money.zero();

  @Test
  void keepsEveryPrintedAmountAndTheSource() {
    CoverageExample example =
        new CoverageExample(
            CoverageScenario.SIMPLE_FRACTURE,
            Money.of("2800.00"),
            Money.of("1500.00"),
            Money.of("300.00"),
            Money.of("100.00"),
            ZERO,
            MAX_AMOUNT,
            CELL);

    assertThat(example.scenario()).isEqualTo(CoverageScenario.SIMPLE_FRACTURE);
    assertThat(example.totalExampleCost()).isEqualByComparingTo(Money.of("2800.00"));
    assertThat(example.deductible()).isEqualByComparingTo(Money.of("1500.00"));
    assertThat(example.copays()).isEqualByComparingTo(Money.of("300.00"));
    assertThat(example.coinsurance()).isEqualByComparingTo(Money.of("100.00"));
    assertThat(example.notCovered()).isEqualByComparingTo(ZERO);
    assertThat(example.total()).isEqualByComparingTo(MAX_AMOUNT);
    assertThat(example.source()).isEqualTo(CELL);
  }

  @ParameterizedTest(name = "{0} = {1}")
  @MethodSource("invalidAmounts")
  void rejectsAnAmountThatIsMissingOrOutOfRange(
      String field, Money bad, Function<Money, CoverageExample> build, String message) {
    assertThatThrownBy(() -> build.apply(bad))
        .isExactlyInstanceOf(ValidationException.class)
        .hasMessage(message);
  }

  @Test
  void rejectsNullScenario() {
    assertThatThrownBy(() -> new CoverageExample(null, ZERO, ZERO, ZERO, ZERO, ZERO, ZERO, CELL))
        .isExactlyInstanceOf(ValidationException.class)
        .hasMessage("scenario must not be null");
  }

  @Test
  void rejectsNullSource() {
    assertThatThrownBy(() ->
            new CoverageExample(
                CoverageScenario.HAVING_BABY, ZERO, ZERO, ZERO, ZERO, ZERO, ZERO, null))
        .isExactlyInstanceOf(ValidationException.class)
        .hasMessage("source must not be null");
  }

  static Stream<Arguments> invalidAmounts() {
    return Stream.of(
            field("totalExampleCost", m -> example(m, ZERO, ZERO, ZERO, ZERO, ZERO)),
            field("deductible", m -> example(ZERO, m, ZERO, ZERO, ZERO, ZERO)),
            field("copays", m -> example(ZERO, ZERO, m, ZERO, ZERO, ZERO)),
            field("coinsurance", m -> example(ZERO, ZERO, ZERO, m, ZERO, ZERO)),
            field("notCovered", m -> example(ZERO, ZERO, ZERO, ZERO, m, ZERO)),
            field("total", m -> example(ZERO, ZERO, ZERO, ZERO, ZERO, m)))
        .flatMap(Function.identity());
  }

  // Three invalid values for one field: missing, below 0.00 and above the maximum.
  private static Stream<Arguments> field(String name, Function<Money, CoverageExample> build) {
    String range = name + " must be between 0.00 and 9999999.99";
    return Stream.of(
        Arguments.of(name, null, build, name + " must not be null"),
        Arguments.of(name, NEGATIVE_AMOUNT, build, range),
        Arguments.of(name, ABOVE_MAX_AMOUNT, build, range));
  }

  private static CoverageExample example(
      Money cost,
      Money deductible,
      Money copays,
      Money coinsurance,
      Money notCovered,
      Money total) {
    return new CoverageExample(
        CoverageScenario.HAVING_BABY,
        cost,
        deductible,
        copays,
        coinsurance,
        notCovered,
        total,
        CELL);
  }
}
