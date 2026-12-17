package app.cairn.engine;

import static app.cairn.engine.EngineFixtures.ER_SOURCE;
import static app.cairn.engine.EngineFixtures.OTHER_PRICE_SOURCE;
import static app.cairn.engine.EngineFixtures.PRICE_SOURCE;
import static app.cairn.engine.EngineFixtures.RULE_CELL;
import static app.cairn.engine.EngineFixtures.copay;
import static app.cairn.engine.EngineFixtures.copayPlusCoinsurance;
import static app.cairn.engine.EngineFixtures.money;
import static app.cairn.engine.EngineFixtures.plan;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import app.cairn.common.CoverageTier;
import app.cairn.common.LimitKind;
import app.cairn.common.Network;
import app.cairn.common.Service;
import app.cairn.common.SourceRef;
import app.cairn.validate.ValidatedPlan;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Criterion 5 (D8a, R1a): an unprinted ER physician row is priced inside the facility visit. */
class ErPhysicianMergeTest {

  private static final PriceAssumptions ER_PRICES =
      new PriceAssumptions(
          Map.of(
              Service.ER_FACILITY, new PriceAssumption(money("1000.00"), PRICE_SOURCE),
              Service.ER_PHYSICIAN, new PriceAssumption(money("300.00"), OTHER_PRICE_SOURCE)));
  private static final SourceRef MERGED_PRICE_SOURCE =
      new SourceRef.Computed(List.of(PRICE_SOURCE, OTHER_PRICE_SOURCE));

  private final CostEngine engine = new CostEngine();

  private static ValidatedPlan planWithoutPhysicianRow() {
    return plan()
        .limit(LimitKind.DEDUCTIBLE, "0.00")
        .rule(Service.ER_FACILITY, copayPlusCoinsurance("150.00", "0.2000", true))
        .notPrinted(Service.ER_PHYSICIAN)
        .build();
  }

  private static UsageProfile visits(int facility, int physician) {
    return new UsageProfile(Map.of(Service.ER_FACILITY, facility, Service.ER_PHYSICIAN, physician));
  }

  private Estimate estimate(ValidatedPlan plan, UsageProfile usage) {
    EstimateResult result = engine.estimate(plan, usage, CoverageTier.SELF, ER_PRICES);
    assertThat(result).isInstanceOf(EstimateResult.Estimated.class);
    return ((EstimateResult.Estimated) result).estimate();
  }

  @Test
  void physicianPriceIsAddedToTheFacilityVisitAndTheCopayIsChargedOnce() {
    Estimate estimate = estimate(planWithoutPhysicianRow(), visits(1, 1));

    EstimateLine line = estimate.lines().getFirst();
    assertThat(estimate.lines()).hasSize(1);
    assertThat(line.service()).isEqualTo(Service.ER_FACILITY);
    assertThat(line.price()).isEqualByComparingTo(money("1300.00"));
    assertThat(line.copay()).isEqualByComparingTo(money("150.00"));
    assertThat(line.coinsurance()).isEqualByComparingTo(money("230.00"));
    assertThat(line.share()).isEqualByComparingTo(money("380.00"));
    assertThat(line.priceSource()).isEqualTo(MERGED_PRICE_SOURCE);
    assertThat(line.ruleSource()).isEqualTo(ER_SOURCE);
    assertThat(estimate.noRule()).isEmpty();
    assertThat(estimate.complete()).isTrue();
  }

  @Test
  void eachVisitIsMergedSeparately() {
    Estimate estimate = estimate(planWithoutPhysicianRow(), visits(2, 2));

    assertThat(estimate.lines()).hasSize(2);
    assertThat(estimate.lines())
        .allSatisfy(line -> assertThat(line.share()).isEqualByComparingTo(money("380.00")));
    assertThat(estimate.counted()).isEqualByComparingTo(money("760.00"));
  }

  @Test
  void facilityVisitsBeyondThePhysicianVisitsStayUnmerged() {
    Estimate estimate = estimate(planWithoutPhysicianRow(), visits(2, 1));

    assertThat(estimate.lines()).hasSize(2);
    assertThat(estimate.lines().get(0).price()).isEqualByComparingTo(money("1300.00"));
    assertThat(estimate.lines().get(0).ruleSource()).isEqualTo(ER_SOURCE);
    EstimateLine unmerged = estimate.lines().get(1);
    assertThat(unmerged.price()).isEqualByComparingTo(money("1000.00"));
    assertThat(unmerged.priceSource()).isEqualTo(PRICE_SOURCE);
    assertThat(unmerged.ruleSource()).isEqualTo(RULE_CELL);
    assertThat(unmerged.share()).isEqualByComparingTo(money("320.00"));
  }

  @Test
  void morePhysicianThanFacilityVisitsIsACallerBug() {
    ValidatedPlan plan = planWithoutPhysicianRow();
    UsageProfile usage = visits(1, 2);

    assertThatThrownBy(() -> engine.estimate(plan, usage, CoverageTier.SELF, ER_PRICES))
        .isInstanceOf(EngineInputException.class)
        .hasMessage("emergency physician visits exceed facility visits");
  }

  @Test
  void withoutAFacilityRuleBothServicesHaveNoRuleAndNoErLineIsEmitted() {
    ValidatedPlan plan =
        plan()
            .rule(Service.ER_FACILITY, Network.OUT_OF_NETWORK, copay("150.00", false))
            .notPrinted(Service.ER_PHYSICIAN)
            .build();

    Estimate estimate = estimate(plan, visits(1, 1));

    assertThat(estimate.lines()).isEmpty();
    assertThat(estimate.noRule()).containsExactly(Service.ER_FACILITY, Service.ER_PHYSICIAN);
    assertThat(estimate.complete()).isFalse();
  }

  @Test
  void printedPhysicianRowIsPricedOnItsOwn() {
    ValidatedPlan plan =
        plan()
            .limit(LimitKind.DEDUCTIBLE, "0.00")
            .rule(Service.ER_FACILITY, copayPlusCoinsurance("150.00", "0.2000", true))
            .rule(Service.ER_PHYSICIAN, copay("50.00", false))
            .build();

    Estimate estimate = estimate(plan, visits(1, 2));

    assertThat(estimate.lines())
        .extracting(EstimateLine::service)
        .containsExactly(Service.ER_FACILITY, Service.ER_PHYSICIAN, Service.ER_PHYSICIAN);
    assertThat(estimate.lines().get(0).share()).isEqualByComparingTo(money("320.00"));
    assertThat(estimate.lines().get(1).share()).isEqualByComparingTo(money("50.00"));
    assertThat(estimate.lines().get(1).ruleSource()).isEqualTo(RULE_CELL);
  }

  @Test
  void physicianRowNotPrintedAndNoPhysicianVisitsLeavesFacilityVisitsAlone() {
    Estimate estimate = estimate(planWithoutPhysicianRow(), visits(1, 0));

    assertThat(estimate.lines())
        .singleElement()
        .satisfies(line -> {
          assertThat(line.price()).isEqualByComparingTo(money("1000.00"));
          assertThat(line.ruleSource()).isEqualTo(RULE_CELL);
        });
  }
}
