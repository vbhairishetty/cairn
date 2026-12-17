package app.cairn.engine.internal;

import static app.cairn.engine.EngineFixtures.OTHER_PRICE_SOURCE;
import static app.cairn.engine.EngineFixtures.PREVENTIVE_SOURCE;
import static app.cairn.engine.EngineFixtures.PRICE_SOURCE;
import static app.cairn.engine.EngineFixtures.RULE_CELL;
import static app.cairn.engine.EngineFixtures.coinsurance;
import static app.cairn.engine.EngineFixtures.copay;
import static app.cairn.engine.EngineFixtures.copayPlusCoinsurance;
import static app.cairn.engine.EngineFixtures.free;
import static app.cairn.engine.EngineFixtures.money;
import static app.cairn.engine.EngineFixtures.notCovered;
import static app.cairn.engine.EngineFixtures.plan;
import static org.assertj.core.api.Assertions.assertThat;

import app.cairn.common.LimitKind;
import app.cairn.common.LimitTier;
import app.cairn.common.Network;
import app.cairn.common.Service;
import app.cairn.engine.EstimateLine;
import app.cairn.validate.ValidatedPlan;
import java.util.List;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/** Criteria 1, 3 and 6: each step of design section 6 with hand-worked numbers. */
class CostCalculatorStepsTest {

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
  }

  @Nested
  class Step1Preventive {

    @ParameterizedTest
    @EnumSource(
        value = Network.class,
        names = {"IN_NETWORK", "PREFERRED"})
    void inNetworkOrPreferredPreventiveCostsNothingWhateverTheRule(Network network) {
      ValidatedPlan plan =
          plan()
              .limit(LimitKind.DEDUCTIBLE, LimitTier.INDIVIDUAL, network, "1500.00")
              .rule(Service.PREVENTIVE, network, coinsurance("0.2000", true))
              .build();

      Breakdown result =
          CostCalculator.run(
              plan, LimitTier.INDIVIDUAL, network, List.of(covered(Service.PREVENTIVE, "250.00")));

      EstimateLine line = result.lines().getFirst();
      assertParts(line, "0.00", "0.00", "0.00", "0.00");
      assertThat(line.price()).isEqualByComparingTo(money("250.00"));
      assertThat(line.network()).isEqualTo(network);
      assertThat(line.ruleSource()).isEqualTo(PREVENTIVE_SOURCE);
      assertThat(line.priceSource()).isEqualTo(PRICE_SOURCE);
      assertThat(result.counted()).isEqualByComparingTo(money("0.00"));
    }

    @Test
    void preventiveWinsOverAMissingRule() {
      Breakdown result = run(plan().build(), covered(Service.PREVENTIVE, "250.00"));

      assertThat(result.noRule()).isEmpty();
      assertThat(result.lines())
          .singleElement()
          .extracting(EstimateLine::ruleSource)
          .isEqualTo(PREVENTIVE_SOURCE);
    }

    @Test
    void outOfNetworkPreventiveUsesItsRule() {
      ValidatedPlan plan =
          plan()
              .rule(Service.PREVENTIVE, Network.OUT_OF_NETWORK, coinsurance("0.4000", false))
              .build();

      Breakdown result =
          CostCalculator.run(
              plan,
              LimitTier.INDIVIDUAL,
              Network.OUT_OF_NETWORK,
              List.of(covered(Service.PREVENTIVE, "250.00")));

      assertParts(result.lines().getFirst(), "0.00", "0.00", "100.00", "100.00");
      assertThat(result.lines().getFirst().ruleSource()).isEqualTo(RULE_CELL);
    }
  }

  @Nested
  class MissingRule {

    @Test
    void aMissingRuleRecordsTheServiceAndEmitsNoLine() {
      Breakdown result = run(plan().build(), covered(Service.SPECIALIST, "300.00"));

      assertThat(result.noRule()).containsExactly(Service.SPECIALIST);
      assertThat(result.lines()).isEmpty();
      assertThat(result.counted()).isEqualByComparingTo(money("0.00"));
      assertThat(result.notCounted()).isEqualByComparingTo(money("0.00"));
    }

    @Test
    void aRuleForAnotherNetworkIsNotUsed() {
      ValidatedPlan plan =
          plan().rule(Service.SPECIALIST, Network.IN_NETWORK, copay("30.00", false)).build();

      Breakdown result =
          CostCalculator.run(
              plan,
              LimitTier.INDIVIDUAL,
              Network.OUT_OF_NETWORK,
              List.of(covered(Service.SPECIALIST, "300.00")));

      assertThat(result.noRule()).containsExactly(Service.SPECIALIST);
      assertThat(result.lines()).isEmpty();
    }
  }

  @Nested
  class Step2CopayWithoutDeductible {

    @Test
    void copayIsChargedWhenBelowThePrice() {
      ValidatedPlan plan = plan().rule(Service.PRIMARY_CARE, copay("30.00", false)).build();

      Breakdown result = run(plan, covered(Service.PRIMARY_CARE, "150.00"));

      assertParts(result.lines().getFirst(), "0.00", "30.00", "0.00", "30.00");
      assertThat(result.lines().getFirst().ruleSource()).isEqualTo(RULE_CELL);
    }

    @Test
    void copayAboveThePriceIsChargedAsThePrice() {
      ValidatedPlan plan = plan().rule(Service.PRIMARY_CARE, copay("30.00", false)).build();

      Breakdown result = run(plan, covered(Service.PRIMARY_CARE, "20.00"));

      assertParts(result.lines().getFirst(), "0.00", "20.00", "0.00", "20.00");
      assertThat(result.counted()).isEqualByComparingTo(money("20.00"));
    }

    @Test
    void copayBeforeDeductibleIsChargedEvenWhenDeductibleUnmetAndLeavesItUnmet() {
      ValidatedPlan plan =
          plan()
              .limit(LimitKind.DEDUCTIBLE, "500.00")
              .rule(Service.PRIMARY_CARE, copay("30.00", false))
              .rule(Service.SPECIALIST, coinsurance("0.2000", true))
              .build();

      Breakdown result =
          run(plan, covered(Service.PRIMARY_CARE, "150.00"), covered(Service.SPECIALIST, "600.00"));

      assertParts(result.lines().get(0), "0.00", "30.00", "0.00", "30.00");
      assertParts(result.lines().get(1), "500.00", "0.00", "20.00", "520.00");
    }

    @Test
    void freeWithoutDeductibleCostsNothing() {
      ValidatedPlan plan =
          plan()
              .limit(LimitKind.DEDUCTIBLE, "500.00")
              .rule(Service.URGENT_CARE, free(false))
              .build();

      Breakdown result = run(plan, covered(Service.URGENT_CARE, "200.00"));

      assertParts(result.lines().getFirst(), "0.00", "0.00", "0.00", "0.00");
    }

    @Test
    void coinsuranceWithoutDeductibleIsTheRateTimesThePrice() {
      ValidatedPlan plan =
          plan()
              .limit(LimitKind.DEDUCTIBLE, "500.00")
              .rule(Service.IMAGING, coinsurance("0.2000", false))
              .build();

      Breakdown result = run(plan, covered(Service.IMAGING, "333.33"));

      assertParts(result.lines().getFirst(), "0.00", "0.00", "66.67", "66.67");
    }
  }

  @Nested
  class Step3Deductible {

    @Test
    void claimBelowTheDeductibleIsPaidInFullTowardIt() {
      ValidatedPlan plan =
          plan()
              .limit(LimitKind.DEDUCTIBLE, "1500.00")
              .rule(Service.IMAGING, coinsurance("0.2000", true))
              .build();

      Breakdown result = run(plan, covered(Service.IMAGING, "1000.00"));

      assertParts(result.lines().getFirst(), "1000.00", "0.00", "0.00", "1000.00");
      assertThat(result.counted()).isEqualByComparingTo(money("1000.00"));
    }

    @Test
    void claimSpanningTheDeductiblePaysTheRestAsStep4() {
      ValidatedPlan plan =
          plan()
              .limit(LimitKind.DEDUCTIBLE, "300.00")
              .rule(Service.IMAGING, coinsurance("0.2000", true))
              .build();

      Breakdown result = run(plan, covered(Service.IMAGING, "500.00"));

      assertParts(result.lines().getFirst(), "300.00", "0.00", "40.00", "340.00");
    }

    @Test
    void eventsAreChargedInTheOrderGiven() {
      ValidatedPlan plan =
          plan()
              .limit(LimitKind.DEDUCTIBLE, "300.00")
              .rule(Service.IMAGING, coinsurance("0.2000", true))
              .build();

      Breakdown result =
          run(plan, covered(Service.IMAGING, "100.00"), covered(Service.IMAGING, "500.00"));

      assertParts(result.lines().get(0), "100.00", "0.00", "0.00", "100.00");
      assertParts(result.lines().get(1), "200.00", "0.00", "60.00", "260.00");
    }

    @Test
    void freeAfterDeductiblePaysTheDeductiblePartOnly() {
      ValidatedPlan plan =
          plan()
              .limit(LimitKind.DEDUCTIBLE, "200.00")
              .rule(Service.HOSPITAL_FACILITY, free(true))
              .build();

      Breakdown result =
          run(
              plan,
              covered(Service.HOSPITAL_FACILITY, "300.00"),
              covered(Service.HOSPITAL_FACILITY, "300.00"));

      assertParts(result.lines().get(0), "200.00", "0.00", "0.00", "200.00");
      assertParts(result.lines().get(1), "0.00", "0.00", "0.00", "0.00");
    }

    @Test
    void copayAfterDeductibleChargesTheCopayOnTheRest() {
      ValidatedPlan plan =
          plan()
              .limit(LimitKind.DEDUCTIBLE, "100.00")
              .rule(Service.SPECIALIST, copay("30.00", true))
              .build();

      Breakdown result = run(plan, covered(Service.SPECIALIST, "150.00"));

      assertParts(result.lines().getFirst(), "100.00", "30.00", "0.00", "130.00");
    }

    @Test
    void absentDeductibleIsZero() {
      ValidatedPlan plan = plan().rule(Service.IMAGING, coinsurance("0.2000", true)).build();

      Breakdown result = run(plan, covered(Service.IMAGING, "500.00"));

      assertParts(result.lines().getFirst(), "0.00", "0.00", "100.00", "100.00");
    }

    @Test
    void limitsAreTakenForTheGivenTier() {
      ValidatedPlan plan =
          plan()
              .limit(LimitKind.DEDUCTIBLE, LimitTier.INDIVIDUAL, Network.IN_NETWORK, "100.00")
              .limit(LimitKind.DEDUCTIBLE, LimitTier.FAMILY, Network.IN_NETWORK, "400.00")
              .rule(Service.IMAGING, coinsurance("0.2000", true))
              .build();

      Breakdown result =
          CostCalculator.run(
              plan,
              LimitTier.FAMILY,
              Network.IN_NETWORK,
              List.of(covered(Service.IMAGING, "500.00")));

      assertParts(result.lines().getFirst(), "400.00", "0.00", "20.00", "420.00");
    }

    @Test
    void limitsAreTakenForTheExactNetworkWithNoFallback() {
      ValidatedPlan plan =
          plan()
              .limit(LimitKind.DEDUCTIBLE, "1500.00")
              .limit(LimitKind.OOP_MAX, "100.00")
              .rule(Service.IMAGING, Network.OUT_OF_NETWORK, coinsurance("0.4000", true))
              .build();

      Breakdown result =
          CostCalculator.run(
              plan,
              LimitTier.INDIVIDUAL,
              Network.OUT_OF_NETWORK,
              List.of(covered(Service.IMAGING, "1000.00")));

      EstimateLine line = result.lines().getFirst();
      assertParts(line, "0.00", "0.00", "400.00", "400.00");
      assertThat(line.capped()).isFalse();
      assertThat(line.network()).isEqualTo(Network.OUT_OF_NETWORK);
    }
  }

  @Nested
  class ExactTierAndNetwork {

    @Test
    void pharmacyLimitsAreTakenForTheExactNetworkWithNoFallback() {
      ValidatedPlan plan =
          plan()
              .limit(LimitKind.RX_DEDUCTIBLE, "250.00")
              .limit(LimitKind.RX_OOP_MAX, "100.00")
              .rule(Service.GENERIC_RX, Network.OUT_OF_NETWORK, coinsurance("0.4000", true))
              .build();

      Breakdown result =
          CostCalculator.run(
              plan,
              LimitTier.INDIVIDUAL,
              Network.OUT_OF_NETWORK,
              List.of(covered(Service.GENERIC_RX, "1000.00")));

      EstimateLine line = result.lines().getFirst();
      assertParts(line, "0.00", "0.00", "400.00", "400.00");
      assertThat(line.capped()).isFalse();
    }

    @Test
    void familyTierWithOnlyIndividualLimitsUsesNoDeductibleAndNoMaximum() {
      ValidatedPlan plan =
          plan()
              .limit(LimitKind.DEDUCTIBLE, "1500.00")
              .limit(LimitKind.OOP_MAX, "2000.00")
              .rule(Service.IMAGING, coinsurance("0.2000", true))
              .build();

      Breakdown result =
          CostCalculator.run(
              plan,
              LimitTier.FAMILY,
              Network.IN_NETWORK,
              List.of(covered(Service.IMAGING, "4000.00")));

      EstimateLine line = result.lines().getFirst();
      assertParts(line, "0.00", "0.00", "800.00", "800.00");
      assertThat(line.capped()).isFalse();
    }
  }

  @Nested
  class Step4AfterDeductible {

    @Test
    void copayPlusCoinsuranceWithTheDeductibleMet() {
      ValidatedPlan plan =
          plan()
              .limit(LimitKind.DEDUCTIBLE, "0.00")
              .rule(Service.HOSPITAL_FACILITY, copayPlusCoinsurance("250.00", "0.2000", true))
              .build();

      Breakdown result = run(plan, covered(Service.HOSPITAL_FACILITY, "1250.00"));

      assertParts(result.lines().getFirst(), "0.00", "250.00", "200.00", "450.00");
    }

    @Test
    void copayPlusCoinsuranceWithTheCopayAboveThePriceChargesNoCoinsurance() {
      ValidatedPlan plan =
          plan()
              .rule(Service.HOSPITAL_FACILITY, copayPlusCoinsurance("250.00", "0.2000", false))
              .build();

      Breakdown result = run(plan, covered(Service.HOSPITAL_FACILITY, "100.00"));

      assertParts(result.lines().getFirst(), "0.00", "100.00", "0.00", "100.00");
    }

    @Test
    void copayPlusCoinsuranceWithoutTheExemptionAppliesTheDeductibleFirst() {
      ValidatedPlan plan =
          plan()
              .limit(LimitKind.DEDUCTIBLE, "1250.00")
              .rule(Service.ER_FACILITY, copayPlusCoinsurance("150.00", "0.2000", true))
              .build();

      Breakdown result = run(plan, covered(Service.ER_FACILITY, "357.31"));

      assertParts(result.lines().getFirst(), "357.31", "0.00", "0.00", "357.31");
    }

    @Test
    void coinsurancePartIsRoundedHalfUpToCents() {
      ValidatedPlan plan =
          plan().rule(Service.DIAGNOSTIC_TEST, coinsurance("0.1500", false)).build();

      Breakdown result = run(plan, covered(Service.DIAGNOSTIC_TEST, "0.30"));

      assertParts(result.lines().getFirst(), "0.00", "0.00", "0.05", "0.05");
    }
  }

  @Nested
  class CopaysExemptFromDeductible {

    @Test
    void copayPlusCoinsuranceAppliesDeductibleToCoinsurancePartWhenPlanExemptsCopays() {
      ValidatedPlan plan =
          plan()
              .copaysExempt()
              .limit(LimitKind.DEDUCTIBLE, "1250.00")
              .rule(Service.ER_FACILITY, copayPlusCoinsurance("150.00", "0.2000", true))
              .build();

      Breakdown result = run(plan, covered(Service.ER_FACILITY, "357.31"));

      assertParts(result.lines().getFirst(), "207.31", "150.00", "0.00", "357.31");
    }

    @Test
    void exemptCopayIsChargedFirstAndTheDeductibleTakesOnlyTheRest() {
      ValidatedPlan plan =
          plan()
              .copaysExempt()
              .limit(LimitKind.DEDUCTIBLE, "100.00")
              .rule(Service.ER_FACILITY, copayPlusCoinsurance("150.00", "0.2000", true))
              .rule(Service.IMAGING, coinsurance("0.2000", true))
              .build();

      Breakdown result =
          run(plan, covered(Service.ER_FACILITY, "500.00"), covered(Service.IMAGING, "100.00"));

      assertParts(result.lines().get(0), "100.00", "150.00", "50.00", "300.00");
      assertParts(result.lines().get(1), "0.00", "0.00", "20.00", "20.00");
    }

    @Test
    void exemptionDoesNotApplyWhenTheRuleDoesNotWaitForTheDeductible() {
      ValidatedPlan plan =
          plan()
              .copaysExempt()
              .limit(LimitKind.DEDUCTIBLE, "1250.00")
              .rule(Service.ER_FACILITY, copayPlusCoinsurance("150.00", "0.2000", false))
              .build();

      Breakdown result = run(plan, covered(Service.ER_FACILITY, "357.31"));

      assertParts(result.lines().getFirst(), "0.00", "150.00", "41.46", "191.46");
    }

    @Test
    void exemptionDoesNotChangeABareCopayAfterDeductible() {
      ValidatedPlan plan =
          plan()
              .copaysExempt()
              .limit(LimitKind.DEDUCTIBLE, "100.00")
              .rule(Service.SPECIALIST, copay("30.00", true))
              .build();

      Breakdown result = run(plan, covered(Service.SPECIALIST, "150.00"));

      assertParts(result.lines().getFirst(), "100.00", "30.00", "0.00", "130.00");
    }
  }

  @Nested
  class Step5OutOfPocketMaximum {

    @Test
    void capReachedMidEventStopsTheShareAtTheMaximum() {
      ValidatedPlan plan =
          plan()
              .limit(LimitKind.DEDUCTIBLE, "300.00")
              .limit(LimitKind.OOP_MAX, "100.00")
              .rule(Service.IMAGING, coinsurance("0.2000", true))
              .build();

      Breakdown result = run(plan, covered(Service.IMAGING, "500.00"));

      EstimateLine line = result.lines().getFirst();
      assertParts(line, "100.00", "0.00", "0.00", "100.00");
      assertThat(line.capped()).isTrue();
      assertThat(result.counted()).isEqualByComparingTo(money("100.00"));
    }

    @Test
    void sameCaseWithoutAMaximumIsNotCapped() {
      ValidatedPlan plan =
          plan()
              .limit(LimitKind.DEDUCTIBLE, "300.00")
              .rule(Service.IMAGING, coinsurance("0.2000", true))
              .build();

      Breakdown result = run(plan, covered(Service.IMAGING, "500.00"));

      assertParts(result.lines().getFirst(), "300.00", "0.00", "40.00", "340.00");
      assertThat(result.lines().getFirst().capped()).isFalse();
    }

    @Test
    void exemptBranchCappedKeepsTheCopayFirstPaid() {
      ValidatedPlan plan =
          plan()
              .copaysExempt()
              .limit(LimitKind.DEDUCTIBLE, "1250.00")
              .limit(LimitKind.OOP_MAX, "100.00")
              .rule(Service.ER_FACILITY, copayPlusCoinsurance("150.00", "0.2000", true))
              .build();

      Breakdown result = run(plan, covered(Service.ER_FACILITY, "357.31"));

      EstimateLine line = result.lines().getFirst();
      assertParts(line, "0.00", "100.00", "0.00", "100.00");
      assertThat(line.capped()).isTrue();
    }

    @Test
    void reachingTheMaximumExactlyIsNotCapped() {
      ValidatedPlan plan =
          plan()
              .limit(LimitKind.OOP_MAX, "30.00")
              .rule(Service.PRIMARY_CARE, copay("30.00", false))
              .build();

      Breakdown result =
          run(
              plan,
              covered(Service.PRIMARY_CARE, "150.00"),
              covered(Service.PRIMARY_CARE, "150.00"));

      assertThat(result.lines().get(0).capped()).isFalse();
      assertParts(result.lines().get(1), "0.00", "0.00", "0.00", "0.00");
      assertThat(result.lines().get(1).capped()).isTrue();
      assertThat(result.counted()).isEqualByComparingTo(money("30.00"));
    }

    @Test
    void unlimitedMaximumNeverCaps() {
      ValidatedPlan plan =
          plan()
              .unlimited(LimitKind.OOP_MAX)
              .rule(Service.HOSPITAL_FACILITY, coinsurance("1.0000", false))
              .build();

      Breakdown result = run(plan, covered(Service.HOSPITAL_FACILITY, "99999.99"));

      assertThat(result.lines().getFirst().capped()).isFalse();
      assertThat(result.counted()).isEqualByComparingTo(money("99999.99"));
    }
  }

  @Nested
  class Step6NotCovered {

    @Test
    void notCoveredCountsInFullOutsideTheMaximumAndIsNeverCapped() {
      ValidatedPlan plan =
          plan()
              .limit(LimitKind.DEDUCTIBLE, "500.00")
              .limit(LimitKind.OOP_MAX, "0.00")
              .rule(Service.CHILD_GLASSES, notCovered())
              .build();

      Breakdown result = run(plan, covered(Service.CHILD_GLASSES, "500.00"));

      EstimateLine line = result.lines().getFirst();
      assertThat(line.notCovered()).isEqualByComparingTo(money("500.00"));
      assertParts(line, "0.00", "0.00", "0.00", "0.00");
      assertThat(line.capped()).isFalse();
      assertThat(line.ruleSource()).isEqualTo(RULE_CELL);
      assertThat(result.notCounted()).isEqualByComparingTo(money("500.00"));
      assertThat(result.counted()).isEqualByComparingTo(money("0.00"));
    }

    @Test
    void notCoveredDoesNotReduceTheDeductible() {
      ValidatedPlan plan =
          plan()
              .limit(LimitKind.DEDUCTIBLE, "500.00")
              .rule(Service.CHILD_GLASSES, notCovered())
              .rule(Service.IMAGING, coinsurance("0.2000", true))
              .build();

      Breakdown result =
          run(plan, covered(Service.CHILD_GLASSES, "500.00"), covered(Service.IMAGING, "500.00"));

      assertParts(result.lines().get(1), "500.00", "0.00", "0.00", "500.00");
    }

    @Test
    void excludedEventAddsToNotCountedOnlyAndEmitsAnExcludedLine() {
      ValidatedPlan plan =
          plan()
              .limit(LimitKind.DEDUCTIBLE, "500.00")
              .limit(LimitKind.OOP_MAX, "0.00")
              .rule(Service.IMAGING, coinsurance("0.2000", true))
              .build();

      Breakdown result =
          run(
              plan,
              new CostEvent.Excluded(money("700.00"), OTHER_PRICE_SOURCE),
              covered(Service.IMAGING, "100.00"));

      assertThat(result.notCounted()).isEqualByComparingTo(money("700.00"));
      assertThat(result.counted()).isEqualByComparingTo(money("0.00"));
      assertThat(result.excluded())
          .containsExactly(new ExcludedLine(money("700.00"), OTHER_PRICE_SOURCE));
      assertThat(result.lines())
          .singleElement()
          .extracting(EstimateLine::service)
          .isEqualTo(Service.IMAGING);
    }
  }

  @Nested
  class PharmacyLimits {

    @Test
    void rxRuleUsesRxDeductibleWhenPlanPrintsOne() {
      ValidatedPlan plan =
          plan()
              .limit(LimitKind.DEDUCTIBLE, "1000.00")
              .limit(LimitKind.RX_DEDUCTIBLE, "250.00")
              .rule(Service.PREFERRED_BRAND_RX, coinsurance("0.2000", true))
              .build();

      Breakdown result = run(plan, covered(Service.PREFERRED_BRAND_RX, "300.00"));

      assertParts(result.lines().getFirst(), "250.00", "0.00", "10.00", "260.00");
    }

    @Test
    void rxDeductiblePaymentsLeaveTheMedicalDeductibleUntouched() {
      ValidatedPlan plan =
          plan()
              .limit(LimitKind.DEDUCTIBLE, "1000.00")
              .limit(LimitKind.RX_DEDUCTIBLE, "250.00")
              .rule(Service.PREFERRED_BRAND_RX, coinsurance("0.2000", true))
              .rule(Service.IMAGING, coinsurance("0.2000", true))
              .build();

      Breakdown result =
          run(
              plan,
              covered(Service.PREFERRED_BRAND_RX, "300.00"),
              covered(Service.IMAGING, "1000.00"));

      assertParts(result.lines().get(1), "1000.00", "0.00", "0.00", "1000.00");
    }

    @Test
    void pharmacyClaimWithNoRxDeductibleUsesTheMedicalOne() {
      ValidatedPlan plan =
          plan()
              .limit(LimitKind.DEDUCTIBLE, "200.00")
              .rule(Service.GENERIC_RX, coinsurance("0.2000", true))
              .rule(Service.IMAGING, coinsurance("0.2000", true))
              .build();

      Breakdown result =
          run(plan, covered(Service.GENERIC_RX, "300.00"), covered(Service.IMAGING, "100.00"));

      assertParts(result.lines().get(0), "200.00", "0.00", "20.00", "220.00");
      assertParts(result.lines().get(1), "0.00", "0.00", "20.00", "20.00");
    }

    @Test
    void pharmacyClaimWithNoRxMaximumCountsTowardTheMedicalOne() {
      ValidatedPlan plan =
          plan()
              .limit(LimitKind.OOP_MAX, "100.00")
              .rule(Service.GENERIC_RX, coinsurance("0.5000", false))
              .rule(Service.IMAGING, coinsurance("0.2000", false))
              .build();

      Breakdown result =
          run(plan, covered(Service.GENERIC_RX, "500.00"), covered(Service.IMAGING, "100.00"));

      assertParts(result.lines().get(0), "0.00", "0.00", "100.00", "100.00");
      assertParts(result.lines().get(1), "0.00", "0.00", "0.00", "0.00");
      assertThat(result.lines().get(1).capped()).isTrue();
    }

    @Test
    void rxMaximumOfNoMaximumLeavesTheMedicalMaximumUntouched() {
      ValidatedPlan plan =
          plan()
              .limit(LimitKind.DEDUCTIBLE, "0.00")
              .limit(LimitKind.OOP_MAX, "3000.00")
              .unlimited(LimitKind.RX_OOP_MAX)
              .rule(Service.SPECIALTY_RX, coinsurance("0.5000", true))
              .rule(Service.HOSPITAL_FACILITY, coinsurance("0.5000", true))
              .build();

      Breakdown afterDrug = run(plan, covered(Service.SPECIALTY_RX, "5000.00"));
      Breakdown afterBoth =
          run(
              plan,
              covered(Service.SPECIALTY_RX, "5000.00"),
              covered(Service.HOSPITAL_FACILITY, "10000.00"));

      assertParts(afterDrug.lines().getFirst(), "0.00", "0.00", "2500.00", "2500.00");
      assertThat(afterDrug.lines().getFirst().capped()).isFalse();
      assertThat(afterDrug.counted()).isEqualByComparingTo(money("2500.00"));
      assertParts(afterBoth.lines().get(1), "0.00", "0.00", "3000.00", "3000.00");
      assertThat(afterBoth.counted()).isEqualByComparingTo(money("5500.00"));
    }

    @Test
    void medicalPaymentsLeaveTheRxMaximumUntouched() {
      ValidatedPlan plan =
          plan()
              .limit(LimitKind.OOP_MAX, "100.00")
              .limit(LimitKind.RX_OOP_MAX, "50.00")
              .rule(Service.IMAGING, coinsurance("0.5000", false))
              .rule(Service.GENERIC_RX, coinsurance("0.5000", false))
              .build();

      Breakdown result =
          run(plan, covered(Service.IMAGING, "1000.00"), covered(Service.GENERIC_RX, "1000.00"));

      assertParts(result.lines().get(0), "0.00", "0.00", "100.00", "100.00");
      assertParts(result.lines().get(1), "0.00", "0.00", "50.00", "50.00");
      assertThat(result.counted()).isEqualByComparingTo(money("150.00"));
    }
  }

  @Nested
  class CoveredAsEvents {

    @Test
    void coveredAsIsPricedWithItsServiceRuleButShowsItsRuleSource() {
      ValidatedPlan plan =
          plan().rule(Service.ER_FACILITY, copayPlusCoinsurance("150.00", "0.2000", false)).build();

      Breakdown result =
          run(
              plan,
              new CostEvent.CoveredAs(
                  Service.ER_FACILITY, money("1300.00"), PRICE_SOURCE, OTHER_PRICE_SOURCE));

      EstimateLine line = result.lines().getFirst();
      assertParts(line, "0.00", "150.00", "230.00", "380.00");
      assertThat(line.service()).isEqualTo(Service.ER_FACILITY);
      assertThat(line.ruleSource()).isEqualTo(OTHER_PRICE_SOURCE);
      assertThat(line.priceSource()).isEqualTo(PRICE_SOURCE);
    }
  }
}
