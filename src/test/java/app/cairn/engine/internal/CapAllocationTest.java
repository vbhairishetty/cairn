package app.cairn.engine.internal;

import static app.cairn.engine.EngineFixtures.PRICE_SOURCE;
import static app.cairn.engine.EngineFixtures.coinsurance;
import static app.cairn.engine.EngineFixtures.copay;
import static app.cairn.engine.EngineFixtures.copayPlusCoinsurance;
import static app.cairn.engine.EngineFixtures.money;
import static app.cairn.engine.EngineFixtures.plan;
import static org.assertj.core.api.Assertions.assertThat;

import app.cairn.common.LimitKind;
import app.cairn.common.LimitTier;
import app.cairn.common.Network;
import app.cairn.common.Service;
import app.cairn.engine.EstimateLine;
import app.cairn.validate.ValidatedPlan;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Criterion 2: the parts of a line add up to its share, a capped share is trimmed in reverse order
 * of accrual, and only the deductible part actually paid reduces the deductible (director R3a).
 */
class CapAllocationTest {

  private static CostEvent covered(Service service, String price) {
    return new CostEvent.Covered(service, money(price), PRICE_SOURCE);
  }

  private static Breakdown run(ValidatedPlan plan, CostEvent... events) {
    return CostCalculator.run(plan, LimitTier.INDIVIDUAL, Network.IN_NETWORK, List.of(events));
  }

  private static void assertParts(
      EstimateLine line, String deductible, String copay, String coinsurance, String share) {
    assertThat(line.deductible()).isEqualByComparingTo(money(deductible));
    assertThat(line.copay()).isEqualByComparingTo(money(copay));
    assertThat(line.coinsurance()).isEqualByComparingTo(money(coinsurance));
    assertThat(line.share()).isEqualByComparingTo(money(share));
    assertThat(line.deductible().plus(line.copay()).plus(line.coinsurance()))
        .isEqualByComparingTo(line.share());
  }

  @Test
  void cappedDrugClaimReducesTheSharedMedicalDeductibleOnlyByTheDeductiblePaid() {
    ValidatedPlan plan =
        plan()
            .limit(LimitKind.DEDUCTIBLE, "3000.00")
            .limit(LimitKind.OOP_MAX, "8000.00")
            .limit(LimitKind.RX_OOP_MAX, "1500.00")
            .rule(Service.SPECIALTY_RX, coinsurance("0.2000", true))
            .rule(Service.HOSPITAL_FACILITY, coinsurance("0.2000", true))
            .build();

    Breakdown result =
        run(
            plan,
            covered(Service.SPECIALTY_RX, "5000.00"),
            covered(Service.HOSPITAL_FACILITY, "2000.00"));

    EstimateLine drug = result.lines().get(0);
    assertParts(drug, "1500.00", "0.00", "0.00", "1500.00");
    assertThat(drug.capped()).isTrue();
    EstimateLine medical = result.lines().get(1);
    assertParts(medical, "1500.00", "0.00", "100.00", "1600.00");
    assertThat(medical.capped()).isFalse();
    assertThat(result.counted()).isEqualByComparingTo(money("3100.00"));
  }

  @Test
  void trimTakesCoinsuranceFirstThenCopay() {
    ValidatedPlan plan =
        plan()
            .limit(LimitKind.OOP_MAX, "100.00")
            .rule(Service.HOSPITAL_FACILITY, copayPlusCoinsurance("250.00", "0.2000", false))
            .build();

    Breakdown result = run(plan, covered(Service.HOSPITAL_FACILITY, "1250.00"));

    assertParts(result.lines().getFirst(), "0.00", "100.00", "0.00", "100.00");
    assertThat(result.lines().getFirst().capped()).isTrue();
  }

  @Test
  void trimTakesPartOfTheCoinsuranceOnlyWhenThatIsEnough() {
    ValidatedPlan plan =
        plan()
            .limit(LimitKind.OOP_MAX, "300.00")
            .rule(Service.HOSPITAL_FACILITY, copayPlusCoinsurance("250.00", "0.2000", false))
            .build();

    Breakdown result = run(plan, covered(Service.HOSPITAL_FACILITY, "1250.00"));

    assertParts(result.lines().getFirst(), "0.00", "250.00", "50.00", "300.00");
  }

  @Test
  void trimTakesCopayBeforeDeductibleOutsideTheExemptBranch() {
    ValidatedPlan plan =
        plan()
            .limit(LimitKind.DEDUCTIBLE, "100.00")
            .limit(LimitKind.OOP_MAX, "110.00")
            .rule(Service.SPECIALIST, copay("30.00", true))
            .build();

    Breakdown result = run(plan, covered(Service.SPECIALIST, "150.00"));

    assertParts(result.lines().getFirst(), "100.00", "10.00", "0.00", "110.00");
  }

  @Test
  void exemptBranchTrimsDeductibleBeforeCopay() {
    ValidatedPlan plan =
        plan()
            .copaysExempt()
            .limit(LimitKind.DEDUCTIBLE, "1250.00")
            .limit(LimitKind.OOP_MAX, "200.00")
            .rule(Service.ER_FACILITY, copayPlusCoinsurance("150.00", "0.2000", true))
            .build();

    Breakdown result = run(plan, covered(Service.ER_FACILITY, "357.31"));

    assertParts(result.lines().getFirst(), "50.00", "150.00", "0.00", "200.00");
  }

  @Test
  void deductiblePartStoppedByTheMaximumDoesNotReduceTheDeductible() {
    ValidatedPlan plan =
        plan()
            .limit(LimitKind.DEDUCTIBLE, "1000.00")
            .limit(LimitKind.RX_OOP_MAX, "0.00")
            .rule(Service.GENERIC_RX, coinsurance("0.2000", true))
            .rule(Service.IMAGING, coinsurance("0.2000", true))
            .build();

    Breakdown result =
        run(plan, covered(Service.GENERIC_RX, "400.00"), covered(Service.IMAGING, "1000.00"));

    assertParts(result.lines().get(0), "0.00", "0.00", "0.00", "0.00");
    assertThat(result.lines().get(0).capped()).isTrue();
    assertParts(result.lines().get(1), "1000.00", "0.00", "0.00", "1000.00");
  }

  @Test
  void eventAfterTheMaximumIsFullyTrimmedAndCapped() {
    ValidatedPlan plan =
        plan()
            .limit(LimitKind.DEDUCTIBLE, "300.00")
            .limit(LimitKind.OOP_MAX, "100.00")
            .rule(Service.IMAGING, coinsurance("0.2000", true))
            .build();

    Breakdown result =
        run(plan, covered(Service.IMAGING, "500.00"), covered(Service.IMAGING, "500.00"));

    assertParts(result.lines().get(1), "0.00", "0.00", "0.00", "0.00");
    assertThat(result.lines().get(1).capped()).isTrue();
    assertThat(result.counted()).isEqualByComparingTo(money("100.00"));
  }
}
