package app.cairn.common;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.math.BigDecimal;
import java.util.List;
import java.util.SplittableRandom;
import java.util.function.Function;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

class MoneyGeneratorTest {

  private static final long SEED = 20261130L;
  private static final int DRAWS = 10_000;
  private static final Money MAX = Money.of("9999999999.99");
  private static final Money MIN = Money.of("-9999999999.99");

  private static List<Money> draw(Function<SplittableRandom, Money> source) {
    SplittableRandom random = new SplittableRandom(SEED);
    return Stream.generate(() -> source.apply(random)).limit(DRAWS).toList();
  }

  @Test
  void anyProducesOnlyScaleTwoAmountsWithinRange() {
    List<Money> values = draw(MoneyGenerator::any);

    assertThat(values)
        .allSatisfy(m -> {
          assertThat(m.amount().scale()).isEqualTo(2);
          assertThat(m).isBetween(MIN, MAX);
        });
  }

  @Test
  void anyCoversNegativesZeroAndBothMaximums() {
    List<Money> values = draw(MoneyGenerator::any);

    assertThat(values).contains(Money.zero(), MAX, MIN);
    assertThat(values).anyMatch(Money::isNegative);
    assertThat(values).anyMatch(m -> m.compareTo(Money.zero()) > 0 && m.compareTo(MAX) < 0);
  }

  @Test
  void withinStaysInsideItsLimitAndReachesIt() {
    Money limit = Money.of("1000.00");

    List<Money> values = draw(r -> MoneyGenerator.within(r, 100_000L));

    assertThat(values).allSatisfy(m -> assertThat(m).isBetween(Money.zero().minus(limit), limit));
    assertThat(values).contains(limit, Money.zero().minus(limit), Money.zero());
  }

  @Test
  void withinRejectsALimitOutsideTheColumnRange() {
    SplittableRandom random = new SplittableRandom(SEED);

    assertThatIllegalArgumentException()
        .isThrownBy(() -> MoneyGenerator.within(random, MoneyGenerator.MAX_CENTS + 1));
    assertThatIllegalArgumentException().isThrownBy(() -> MoneyGenerator.within(random, 0L));
  }

  @Test
  void nonNegativeNeverProducesANegativeAndReachesZeroAndTheMaximum() {
    List<Money> values = draw(MoneyGenerator::nonNegative);

    assertThat(values).noneMatch(Money::isNegative);
    assertThat(values).contains(Money.zero(), MAX);
  }

  @Test
  void unitRateStaysBetweenZeroAndOneWithFourDecimalsAndReachesBothEnds() {
    SplittableRandom random = new SplittableRandom(SEED);

    List<BigDecimal> rates =
        Stream.generate(() -> MoneyGenerator.unitRate(random)).limit(DRAWS).toList();

    assertThat(rates)
        .allSatisfy(r -> {
          assertThat(r.scale()).isEqualTo(4);
          assertThat(r).isBetween(BigDecimal.ZERO, BigDecimal.ONE);
        });
    assertThat(rates).anyMatch(r -> r.signum() == 0);
    assertThat(rates).anyMatch(r -> r.compareTo(BigDecimal.ONE) == 0);
  }

  @Test
  void sameSeedGivesTheSameSequence() {
    List<Money> first = draw(MoneyGenerator::any);

    List<Money> second = draw(MoneyGenerator::any);

    assertThat(second).isEqualTo(first);
  }
}
