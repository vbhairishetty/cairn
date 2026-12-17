package app.cairn.engine;

import static app.cairn.engine.EngineFixtures.PRICE_SOURCE;
import static app.cairn.engine.EngineFixtures.copay;
import static app.cairn.engine.EngineFixtures.money;
import static app.cairn.engine.EngineFixtures.plan;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import app.cairn.common.CoverageTier;
import app.cairn.common.Service;
import app.cairn.validate.Premiums;
import app.cairn.validate.ValidatedPlan;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** Criterion 2: low, expected and high are independent estimates of each scenario's usage. */
class ScenariosTest {

  private static final PriceAssumptions ALL_PRICES =
      new PriceAssumptions(
          Map.of(
              Service.PRIMARY_CARE, price("150.00"),
              Service.ER_FACILITY, price("2000.00"),
              Service.ER_PHYSICIAN, price("400.00")));
  private static final PriceAssumptions PRIMARY_CARE_PRICE_ONLY =
      new PriceAssumptions(Map.of(Service.PRIMARY_CARE, price("150.00")));
  private static final Premiums MISSING_PREMIUMS = new Premiums.Missing(true, false);

  private final CostEngine engine = new CostEngine();

  private static PriceAssumption price(String amount) {
    return new PriceAssumption(money(amount), PRICE_SOURCE);
  }

  private static Estimate estimated(EstimateResult result) {
    assertThat(result).isInstanceOf(EstimateResult.Estimated.class);
    return ((EstimateResult.Estimated) result).estimate();
  }

  // Premiums 100.00 x 12; copays without the deductible and no out-of-pocket maximum.
  private static ValidatedPlan copayPlan() {
    return plan()
        .rule(Service.PRIMARY_CARE, copay("30.00", false))
        .rule(Service.ER_FACILITY, copay("250.00", false))
        .rule(Service.ER_PHYSICIAN, copay("50.00", false))
        .build();
  }

  // R1a applies: the plan does not print an emergency room physician row.
  private static EngineFixtures.PlanBuilder planWithoutPhysicianRow() {
    return plan()
        .rule(Service.PRIMARY_CARE, copay("30.00", false))
        .rule(Service.ER_FACILITY, copay("250.00", false))
        .notPrinted(Service.ER_PHYSICIAN);
  }

  @Test
  void eachScenarioIsEstimatedWithItsOwnUsage() {
    UsageProfile expected = new UsageProfile(Map.of(Service.PRIMARY_CARE, 5));

    ScenarioSet set = engine.scenarios(copayPlan(), expected, CoverageTier.SELF, ALL_PRICES);

    // LOW 2 visits, EXPECTED 5, HIGH 10 plus one ER facility and physician visit.
    assertThat(estimated(set.low()).total()).isEqualByComparingTo(money("1260.00"));
    assertThat(estimated(set.expected()).total()).isEqualByComparingTo(money("1350.00"));
    assertThat(estimated(set.high()).total()).isEqualByComparingTo(money("1800.00"));
  }

  @Test
  void eachScenarioEqualsTheEstimateOfItsUsage() {
    ValidatedPlan plan = copayPlan();
    UsageProfile expected = new UsageProfile(Map.of(Service.PRIMARY_CARE, 3));

    ScenarioSet set = engine.scenarios(plan, expected, CoverageTier.FAMILY, ALL_PRICES);

    assertThat(estimated(set.low()))
        .isEqualTo(
            estimated(
                engine.estimate(
                    plan,
                    CostEngine.scenarioUsage(Scenario.LOW, expected),
                    CoverageTier.FAMILY,
                    ALL_PRICES)));
    assertThat(estimated(set.expected()))
        .isEqualTo(estimated(engine.estimate(plan, expected, CoverageTier.FAMILY, ALL_PRICES)));
    assertThat(estimated(set.high()))
        .isEqualTo(
            estimated(
                engine.estimate(
                    plan,
                    CostEngine.scenarioUsage(Scenario.HIGH, expected),
                    CoverageTier.FAMILY,
                    ALL_PRICES)));
  }

  @Test
  void aMissingEmergencyRoomPriceAffectsOnlyHigh() {
    UsageProfile expected = new UsageProfile(Map.of(Service.PRIMARY_CARE, 4));

    ScenarioSet set =
        engine.scenarios(copayPlan(), expected, CoverageTier.SELF, PRIMARY_CARE_PRICE_ONLY);

    assertThat(set.low()).isInstanceOf(EstimateResult.Estimated.class);
    assertThat(set.expected()).isInstanceOf(EstimateResult.Estimated.class);
    assertThat(set.high())
        .isEqualTo(
            new EstimateResult.MissingPrices(Set.of(Service.ER_FACILITY, Service.ER_PHYSICIAN)));
  }

  @Test
  void missingPremiumsMakeEveryScenarioNotComparable() {
    ValidatedPlan plan = plan().premiums(MISSING_PREMIUMS).build();
    UsageProfile expected = new UsageProfile(Map.of(Service.PRIMARY_CARE, 4));

    ScenarioSet set = engine.scenarios(plan, expected, CoverageTier.SELF, ALL_PRICES);

    EstimateResult notComparable = new EstimateResult.NotComparable(true, false);
    assertThat(set.low()).isEqualTo(notComparable);
    assertThat(set.expected()).isEqualTo(notComparable);
    assertThat(set.high()).isEqualTo(notComparable);
    assertThat(set.worst()).isEqualTo(new WorstCase.NotComparable(true, false));
  }

  @Test
  void moreEmergencyPhysicianThanFacilityVisitsThrowsWhereEstimateWould() {
    ValidatedPlan plan = planWithoutPhysicianRow().build();
    UsageProfile expected =
        new UsageProfile(Map.of(Service.ER_FACILITY, 1, Service.ER_PHYSICIAN, 2));

    assertThatThrownBy(() -> engine.scenarios(plan, expected, CoverageTier.SELF, ALL_PRICES))
        .isInstanceOf(EngineInputException.class)
        .hasMessage("emergency physician visits exceed facility visits");
  }

  @Test
  void moreEmergencyPhysicianVisitsWithMissingPremiumsReturnNotComparable() {
    ValidatedPlan plan = planWithoutPhysicianRow().premiums(MISSING_PREMIUMS).build();
    UsageProfile expected =
        new UsageProfile(Map.of(Service.ER_FACILITY, 1, Service.ER_PHYSICIAN, 2));

    ScenarioSet set = engine.scenarios(plan, expected, CoverageTier.SELF, ALL_PRICES);

    EstimateResult notComparable = new EstimateResult.NotComparable(true, false);
    assertThat(set.low()).isEqualTo(notComparable);
    assertThat(set.expected()).isEqualTo(notComparable);
    assertThat(set.high()).isEqualTo(notComparable);
  }

  // Security S1: LOW halves PRIMARY_CARE to 0, so its price check passes and R1a throws there.
  @Test
  void lowCanThrowTheEmergencyRuleWhenExpectedOnlyMissesAPrice() {
    ValidatedPlan plan = planWithoutPhysicianRow().build();
    UsageProfile expected =
        new UsageProfile(
            Map.of(Service.ER_FACILITY, 1, Service.ER_PHYSICIAN, 3, Service.PRIMARY_CARE, 1));
    PriceAssumptions noPrimaryCare =
        new PriceAssumptions(
            Map.of(
                Service.ER_FACILITY, price("2000.00"),
                Service.ER_PHYSICIAN, price("400.00")));

    assertThatThrownBy(() -> engine.scenarios(plan, expected, CoverageTier.SELF, noPrimaryCare))
        .isInstanceOf(EngineInputException.class)
        .hasMessage("emergency physician visits exceed facility visits");
  }

  @Test
  void moreEmergencyPhysicianVisitsWithAMissingPriceReturnMissingPrices() {
    ValidatedPlan plan = planWithoutPhysicianRow().build();
    UsageProfile expected =
        new UsageProfile(
            Map.of(Service.ER_FACILITY, 1, Service.ER_PHYSICIAN, 3, Service.PRIMARY_CARE, 2));
    PriceAssumptions noPrimaryCare =
        new PriceAssumptions(
            Map.of(
                Service.ER_FACILITY, price("2000.00"),
                Service.ER_PHYSICIAN, price("400.00")));

    ScenarioSet set = engine.scenarios(plan, expected, CoverageTier.SELF, noPrimaryCare);

    EstimateResult missing = new EstimateResult.MissingPrices(Set.of(Service.PRIMARY_CARE));
    assertThat(set.low()).isEqualTo(missing);
    assertThat(set.expected()).isEqualTo(missing);
    assertThat(set.high()).isEqualTo(missing);
  }

  @ParameterizedTest(name = "physician {0}, facility {1}")
  @CsvSource({"0, 0", "1, 1", "3, 3", "2, 3", "0, 5", "1, 2", "999, 1000", "1000, 1000"})
  void lowAndHighKeepTheEmergencyRoomRuleWhenExpectedDoes(int physician, int facility) {
    ValidatedPlan plan = planWithoutPhysicianRow().build();
    UsageProfile expected =
        new UsageProfile(Map.of(Service.ER_FACILITY, facility, Service.ER_PHYSICIAN, physician));

    ScenarioSet set = engine.scenarios(plan, expected, CoverageTier.SELF, ALL_PRICES);

    assertThat(set.low()).isInstanceOf(EstimateResult.Estimated.class);
    assertThat(set.expected()).isInstanceOf(EstimateResult.Estimated.class);
    assertThat(set.high()).isInstanceOf(EstimateResult.Estimated.class);
  }

  @Test
  void theExpectedCountCapIsCheckedBeforeAnythingIsComputed() {
    ValidatedPlan plan = plan().premiums(MISSING_PREMIUMS).build();
    UsageProfile expected = new UsageProfile(Map.of(Service.PRIMARY_CARE, 1001));

    assertThatThrownBy(() -> engine.scenarios(plan, expected, CoverageTier.SELF, ALL_PRICES))
        .isInstanceOf(EngineInputException.class)
        .hasMessage("expected counts must be at most 1000");
  }

  @Test
  void nullArgumentsAreRejected() {
    ValidatedPlan plan = copayPlan();
    UsageProfile expected = new UsageProfile(Map.of());

    assertThatThrownBy(() -> engine.scenarios(plan, null, CoverageTier.SELF, ALL_PRICES))
        .isInstanceOf(EngineInputException.class)
        .hasMessage("expected usage must not be null");
    assertThatThrownBy(() -> engine.scenarios(null, expected, CoverageTier.SELF, ALL_PRICES))
        .isInstanceOf(EngineInputException.class)
        .hasMessage("plan must not be null");
    assertThatThrownBy(() -> engine.scenarios(plan, expected, null, ALL_PRICES))
        .isInstanceOf(EngineInputException.class)
        .hasMessage("tier must not be null");
    assertThatThrownBy(() -> engine.scenarios(plan, expected, CoverageTier.SELF, null))
        .isInstanceOf(EngineInputException.class)
        .hasMessage("prices must not be null");
  }

  @Test
  void scenarioSetRejectsNullComponents() {
    EstimateResult result = new EstimateResult.NotComparable(true, false);
    WorstCase worst = new WorstCase.NoMaximum();

    assertThatThrownBy(() -> new ScenarioSet(null, result, result, worst))
        .isInstanceOf(EngineInputException.class)
        .hasMessage("low must not be null");
    assertThatThrownBy(() -> new ScenarioSet(result, null, result, worst))
        .isInstanceOf(EngineInputException.class)
        .hasMessage("expected must not be null");
    assertThatThrownBy(() -> new ScenarioSet(result, result, null, worst))
        .isInstanceOf(EngineInputException.class)
        .hasMessage("high must not be null");
    assertThatThrownBy(() -> new ScenarioSet(result, result, result, null))
        .isInstanceOf(EngineInputException.class)
        .hasMessage("worst must not be null");
  }
}
