package app.cairn.engine;

import static app.cairn.engine.EngineFixtures.PRICE_SOURCE;
import static app.cairn.engine.EngineFixtures.RULE_CELL;
import static org.assertj.core.api.Assertions.assertThat;

import app.cairn.common.CoverageTier;
import app.cairn.common.LimitTier;
import app.cairn.common.Money;
import app.cairn.common.Network;
import app.cairn.common.Service;
import app.cairn.engine.internal.Breakdown;
import app.cairn.engine.internal.CostCalculator;
import app.cairn.engine.internal.CostEvent;
import app.cairn.engine.internal.ExcludedLine;
import app.cairn.validate.ValidatedPlan;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;

/** TM-08 (criterion 9): a stray log line of an engine type must not leak an amount or a count. */
class EngineAmountsNotPrintedSecurityTest {

  // Distinctive values, so any fragment of them in toString is a leak.
  private static final Money AMOUNT = Money.of("8765.43");
  private static final int COUNT = 737;
  private static final List<String> FRAGMENTS = List.of("8765", "765.43", "737");

  private static final EstimateLine LINE =
      new EstimateLine(
          Service.SPECIALIST,
          Network.IN_NETWORK,
          AMOUNT,
          AMOUNT,
          AMOUNT,
          AMOUNT,
          AMOUNT,
          AMOUNT,
          true,
          RULE_CELL,
          PRICE_SOURCE);
  private static final Estimate ESTIMATE =
      new Estimate(
          AMOUNT,
          AMOUNT,
          PRICE_SOURCE,
          AMOUNT,
          AMOUNT,
          AMOUNT,
          PRICE_SOURCE,
          List.of(LINE),
          Set.of(Service.HOSPICE),
          false);
  private static final ExcludedLine EXCLUDED = new ExcludedLine(AMOUNT, PRICE_SOURCE);
  private static final WorstCase.Bounded BOUNDED = new WorstCase.Bounded(AMOUNT, PRICE_SOURCE);
  private static final ScenarioSet SCENARIOS =
      new ScenarioSet(
          new EstimateResult.Estimated(ESTIMATE),
          new EstimateResult.MissingPrices(Set.of(Service.IMAGING)),
          new EstimateResult.NotComparable(true, false),
          BOUNDED);

  static Stream<Arguments> engineTypes() {
    return Stream.of(
        Arguments.of("Estimate", ESTIMATE),
        Arguments.of("EstimateLine", LINE),
        Arguments.of(
            "UsageProfile", new UsageProfile(Map.of(Service.SPECIALIST, COUNT), Network.PREFERRED)),
        Arguments.of("PriceAssumption", new PriceAssumption(AMOUNT, PRICE_SOURCE)),
        Arguments.of(
            "PriceAssumptions",
            new PriceAssumptions(
                Map.of(Service.SPECIALIST, new PriceAssumption(AMOUNT, PRICE_SOURCE)))),
        Arguments.of("Estimated", new EstimateResult.Estimated(ESTIMATE)),
        Arguments.of("NotComparable", new EstimateResult.NotComparable(true, false)),
        Arguments.of("MissingPrices", new EstimateResult.MissingPrices(Set.of(Service.IMAGING))),
        Arguments.of("Covered", new CostEvent.Covered(Service.IMAGING, AMOUNT, PRICE_SOURCE)),
        Arguments.of(
            "CoveredAs",
            new CostEvent.CoveredAs(Service.ER_FACILITY, AMOUNT, PRICE_SOURCE, RULE_CELL)),
        Arguments.of("Excluded", new CostEvent.Excluded(AMOUNT, PRICE_SOURCE)),
        Arguments.of(
            "Breakdown", new Breakdown(AMOUNT, AMOUNT, List.of(LINE), List.of(EXCLUDED), Set.of())),
        Arguments.of("ExcludedLine", EXCLUDED),
        Arguments.of("Bounded", BOUNDED),
        Arguments.of("NoMaximum", new WorstCase.NoMaximum()),
        Arguments.of("NotComparable", new WorstCase.NotComparable(true, false)),
        Arguments.of("ScenarioSet", SCENARIOS));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("engineTypes")
  void toStringPrintsNoAmountOrCount(String type, Object value) {
    String printed = value.toString();

    assertThat(printed).startsWith(type + "[");
    assertThat(FRAGMENTS).allSatisfy(fragment -> assertThat(printed).doesNotContain(fragment));
  }

  @Test
  void estimateAndBreakdownDoNotPrintTheUsageCount() {
    ValidatedPlan plan =
        EngineFixtures.plan()
            .rule(Service.SPECIALIST, EngineFixtures.copay("30.00", false))
            .build();
    UsageProfile usage = new UsageProfile(Map.of(Service.SPECIALIST, COUNT));
    PriceAssumptions prices =
        new PriceAssumptions(
            Map.of(Service.SPECIALIST, new PriceAssumption(Money.of("150.00"), PRICE_SOURCE)));
    List<CostEvent> events =
        Collections.nCopies(
            COUNT, new CostEvent.Covered(Service.SPECIALIST, Money.of("150.00"), PRICE_SOURCE));

    EstimateResult result = new CostEngine().estimate(plan, usage, CoverageTier.SELF, prices);
    Breakdown breakdown =
        CostCalculator.run(plan, LimitTier.INDIVIDUAL, Network.IN_NETWORK, events);

    Estimate estimate = ((EstimateResult.Estimated) result).estimate();
    assertThat(estimate.lines()).hasSize(COUNT);
    assertThat(estimate.toString()).doesNotContain("737");
    assertThat(result.toString()).doesNotContain("737");
    assertThat(breakdown.lines()).hasSize(COUNT);
    assertThat(breakdown.toString()).doesNotContain("737");
  }

  @Test
  void typesPrintCodesKindsAndSizesOnly() {
    assertThat(LINE.toString())
        .isEqualTo("EstimateLine[service=specialist, network=in_network, capped=true]");
    assertThat(ESTIMATE.toString()).isEqualTo("Estimate[noRule=1, complete=false]");
    assertThat(new UsageProfile(Map.of(Service.SPECIALIST, COUNT), Network.PREFERRED).toString())
        .isEqualTo("UsageProfile[services=1, network=preferred]");
    assertThat(new EstimateResult.MissingPrices(Set.of(Service.IMAGING)).toString())
        .isEqualTo("MissingPrices[services=[imaging]]");
    assertThat(new CostEvent.Covered(Service.IMAGING, AMOUNT, PRICE_SOURCE).toString())
        .isEqualTo("Covered[service=imaging]");
  }

  @ParameterizedTest
  @EnumSource(Scenario.class)
  void scenarioPrintsItsNameOnly(Scenario scenario) {
    assertThat(scenario.toString()).isEqualTo(scenario.name());
  }

  @Test
  void scenarioUsagePrintsNoCount() {
    UsageProfile expected = new UsageProfile(Map.of(Service.SPECIALIST, 368));

    UsageProfile high = CostEngine.scenarioUsage(Scenario.HIGH, expected);

    assertThat(high.counts()).containsEntry(Service.SPECIALIST, COUNT - 1);
    assertThat(high.toString()).doesNotContain("736").doesNotContain("368");
  }

  @Test
  void worstCaseAndScenarioSetPrintVariantNamesOnly() {
    assertThat(BOUNDED.toString()).isEqualTo("Bounded[]");
    assertThat(new WorstCase.NoMaximum().toString()).isEqualTo("NoMaximum[]");
    assertThat(new WorstCase.NotComparable(true, false).toString()).isEqualTo("NotComparable[]");
    assertThat(SCENARIOS.toString())
        .isEqualTo(
            "ScenarioSet[low=Estimated, expected=MissingPrices, high=NotComparable,"
                + " worst=Bounded]");
  }
}
