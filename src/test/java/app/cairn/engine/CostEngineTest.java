package app.cairn.engine;

import static app.cairn.engine.EngineFixtures.HSA_SOURCE;
import static app.cairn.engine.EngineFixtures.OTHER_PRICE_SOURCE;
import static app.cairn.engine.EngineFixtures.PREMIUM_SOURCE;
import static app.cairn.engine.EngineFixtures.PRICE_SOURCE;
import static app.cairn.engine.EngineFixtures.coinsurance;
import static app.cairn.engine.EngineFixtures.copay;
import static app.cairn.engine.EngineFixtures.money;
import static app.cairn.engine.EngineFixtures.notCovered;
import static app.cairn.engine.EngineFixtures.plan;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import app.cairn.common.CoverageTier;
import app.cairn.common.LimitKind;
import app.cairn.common.LimitTier;
import app.cairn.common.Network;
import app.cairn.common.Service;
import app.cairn.validate.Premiums;
import app.cairn.validate.ValidatedPlan;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;

/** Criterion 4: premiums, the HSA credit, the total, and the results that are not estimates. */
class CostEngineTest {

  private final CostEngine engine = new CostEngine();

  private static PriceAssumption price(String amount) {
    return new PriceAssumption(money(amount), PRICE_SOURCE);
  }

  private static Estimate estimated(EstimateResult result) {
    assertThat(result).isInstanceOf(EstimateResult.Estimated.class);
    return ((EstimateResult.Estimated) result).estimate();
  }

  @Test
  void totalIsPremiumsPlusCountedPlusNotCountedMinusTheHsaCredit() {
    ValidatedPlan plan =
        plan()
            .premiums(new Premiums.Known(money("123.45"), 26, PREMIUM_SOURCE))
            .hsa("500.00")
            .rule(Service.PRIMARY_CARE, copay("30.00", false))
            .rule(Service.CHILD_GLASSES, notCovered())
            .build();
    UsageProfile usage =
        new UsageProfile(Map.of(Service.PRIMARY_CARE, 3, Service.CHILD_GLASSES, 1));
    PriceAssumptions prices =
        new PriceAssumptions(
            Map.of(Service.PRIMARY_CARE, price("150.00"), Service.CHILD_GLASSES, price("200.00")));

    Estimate estimate = estimated(engine.estimate(plan, usage, CoverageTier.SELF, prices));

    assertThat(estimate.premiums()).isEqualByComparingTo(money("3209.70"));
    assertThat(estimate.premiumsSource()).isEqualTo(PREMIUM_SOURCE);
    assertThat(estimate.counted()).isEqualByComparingTo(money("90.00"));
    assertThat(estimate.notCounted()).isEqualByComparingTo(money("200.00"));
    assertThat(estimate.hsaCredit()).isEqualByComparingTo(money("500.00"));
    assertThat(estimate.hsaSource()).isEqualTo(HSA_SOURCE);
    assertThat(estimate.total()).isEqualByComparingTo(money("2999.70"));
    assertThat(estimate.complete()).isTrue();
    assertThat(estimate.noRule()).isEmpty();
    assertThat(estimate.lines()).hasSize(4);
  }

  @Test
  void negativeTotalIsNeverClamped() {
    ValidatedPlan plan =
        plan()
            .premiums(new Premiums.Known(money("10.00"), 12, PREMIUM_SOURCE))
            .hsa("1000.00")
            .build();

    Estimate estimate =
        estimated(
            engine.estimate(
                plan,
                new UsageProfile(Map.of()),
                CoverageTier.SELF,
                new PriceAssumptions(Map.of())));

    assertThat(estimate.total()).isEqualByComparingTo(money("-880.00"));
    assertThat(estimate.lines()).isEmpty();
  }

  @ParameterizedTest
  @CsvSource({"true,false", "false,true", "true,true"})
  void missingPremiumsAreNotComparable(boolean perPaycheckMissing, boolean paychecksMissing) {
    ValidatedPlan plan =
        plan().premiums(new Premiums.Missing(perPaycheckMissing, paychecksMissing)).build();

    EstimateResult result =
        engine.estimate(
            plan, new UsageProfile(Map.of()), CoverageTier.SELF, new PriceAssumptions(Map.of()));

    assertThat(result)
        .isEqualTo(new EstimateResult.NotComparable(perPaycheckMissing, paychecksMissing));
  }

  @Test
  void notComparableIsCheckedBeforeMissingPrices() {
    ValidatedPlan plan = plan().premiums(new Premiums.Missing(true, false)).build();

    EstimateResult result =
        engine.estimate(
            plan,
            new UsageProfile(Map.of(Service.SPECIALIST, 1)),
            CoverageTier.SELF,
            new PriceAssumptions(Map.of()));

    assertThat(result).isEqualTo(new EstimateResult.NotComparable(true, false));
  }

  @Test
  void notComparableAndMissingPricesComeBeforeTheErVisitCheck() {
    ValidatedPlan missingPremiums =
        plan().premiums(new Premiums.Missing(true, true)).notPrinted(Service.ER_PHYSICIAN).build();
    ValidatedPlan knownPremiums = plan().notPrinted(Service.ER_PHYSICIAN).build();
    UsageProfile physicianOnly = new UsageProfile(Map.of(Service.ER_PHYSICIAN, 1));
    PriceAssumptions noPrices = new PriceAssumptions(Map.of());

    EstimateResult notComparable =
        engine.estimate(missingPremiums, physicianOnly, CoverageTier.SELF, noPrices);
    EstimateResult missingPrices =
        engine.estimate(knownPremiums, physicianOnly, CoverageTier.SELF, noPrices);

    assertThat(notComparable).isEqualTo(new EstimateResult.NotComparable(true, true));
    assertThat(missingPrices)
        .isEqualTo(new EstimateResult.MissingPrices(Set.of(Service.ER_PHYSICIAN)));
  }

  @Test
  void missingPricesListsEveryUsedServiceWithoutAPriceAndNoOther() {
    ValidatedPlan plan = plan().rule(Service.PRIMARY_CARE, copay("30.00", false)).build();
    UsageProfile usage =
        new UsageProfile(
            Map.of(
                Service.SPECIALIST, 2,
                Service.PRIMARY_CARE, 1,
                Service.IMAGING, 0,
                Service.HOSPICE, 1));
    PriceAssumptions prices = new PriceAssumptions(Map.of(Service.PRIMARY_CARE, price("150.00")));

    EstimateResult result = engine.estimate(plan, usage, CoverageTier.SELF, prices);

    assertThat(result).isInstanceOf(EstimateResult.MissingPrices.class);
    assertThat(((EstimateResult.MissingPrices) result).services())
        .containsExactly(Service.SPECIALIST, Service.HOSPICE);
  }

  @Test
  void eventsAreBuiltInServiceOrderWhateverTheMapOrder() {
    ValidatedPlan plan =
        plan()
            .limit(LimitKind.DEDUCTIBLE, "100.00")
            .rule(Service.PRIMARY_CARE, coinsurance("0.2000", true))
            .rule(Service.SPECIALIST, coinsurance("0.2000", true))
            .build();
    Map<Service, Integer> counts = new LinkedHashMap<>();
    counts.put(Service.SPECIALIST, 1);
    counts.put(Service.PRIMARY_CARE, 1);
    PriceAssumptions prices =
        new PriceAssumptions(
            Map.of(Service.SPECIALIST, price("100.00"), Service.PRIMARY_CARE, price("100.00")));

    Estimate estimate =
        estimated(engine.estimate(plan, new UsageProfile(counts), CoverageTier.SELF, prices));

    assertThat(estimate.lines())
        .extracting(EstimateLine::service)
        .containsExactly(Service.PRIMARY_CARE, Service.SPECIALIST);
    assertThat(estimate.lines().get(0).deductible()).isEqualByComparingTo(money("100.00"));
    assertThat(estimate.lines().get(1).share()).isEqualByComparingTo(money("20.00"));
  }

  @Test
  void eachCountIsOneEventAtTheAssumedPriceWithItsSource() {
    ValidatedPlan plan = plan().rule(Service.SPECIALIST, copay("40.00", false)).build();
    PriceAssumptions prices =
        new PriceAssumptions(
            Map.of(Service.SPECIALIST, new PriceAssumption(money("250.00"), OTHER_PRICE_SOURCE)));

    Estimate estimate =
        estimated(
            engine.estimate(
                plan, new UsageProfile(Map.of(Service.SPECIALIST, 3)), CoverageTier.SELF, prices));

    assertThat(estimate.lines()).hasSize(3);
    assertThat(estimate.lines())
        .allSatisfy(line -> {
          assertThat(line.price()).isEqualByComparingTo(money("250.00"));
          assertThat(line.priceSource()).isEqualTo(OTHER_PRICE_SOURCE);
          assertThat(line.share()).isEqualByComparingTo(money("40.00"));
        });
    assertThat(estimate.counted()).isEqualByComparingTo(money("120.00"));
  }

  static Stream<Arguments> tiers() {
    return Stream.of(
        Arguments.of(CoverageTier.SELF, "100.00"),
        Arguments.of(CoverageTier.SELF_SPOUSE, "400.00"),
        Arguments.of(CoverageTier.SELF_CHILDREN, "400.00"),
        Arguments.of(CoverageTier.FAMILY, "400.00"));
  }

  @ParameterizedTest
  @MethodSource("tiers")
  void coverageTierSelectsTheIndividualOrFamilyLimits(CoverageTier tier, String deductible) {
    ValidatedPlan plan =
        plan()
            .limit(LimitKind.DEDUCTIBLE, LimitTier.INDIVIDUAL, Network.IN_NETWORK, "100.00")
            .limit(LimitKind.DEDUCTIBLE, LimitTier.FAMILY, Network.IN_NETWORK, "400.00")
            .rule(Service.IMAGING, coinsurance("0.2000", true))
            .build();

    Estimate estimate =
        estimated(
            engine.estimate(
                plan,
                new UsageProfile(Map.of(Service.IMAGING, 1)),
                tier,
                new PriceAssumptions(Map.of(Service.IMAGING, price("1000.00")))));

    assertThat(estimate.lines().getFirst().deductible()).isEqualByComparingTo(money(deductible));
  }

  @Test
  void usageNetworkIsTheNetworkPriced() {
    ValidatedPlan plan =
        plan()
            .rule(Service.SPECIALIST, Network.IN_NETWORK, copay("40.00", false))
            .rule(Service.SPECIALIST, Network.OUT_OF_NETWORK, coinsurance("0.4000", false))
            .build();

    Estimate estimate =
        estimated(
            engine.estimate(
                plan,
                new UsageProfile(Map.of(Service.SPECIALIST, 1), Network.OUT_OF_NETWORK),
                CoverageTier.SELF,
                new PriceAssumptions(Map.of(Service.SPECIALIST, price("250.00")))));

    assertThat(estimate.lines().getFirst().network()).isEqualTo(Network.OUT_OF_NETWORK);
    assertThat(estimate.lines().getFirst().share()).isEqualByComparingTo(money("100.00"));
  }

  @Test
  void usageProfileDefaultsToInNetwork() {
    assertThat(new UsageProfile(Map.of()).network()).isEqualTo(Network.IN_NETWORK);
  }

  @Test
  void serviceWithoutARuleMakesTheEstimateIncomplete() {
    ValidatedPlan plan = plan().rule(Service.PRIMARY_CARE, copay("30.00", false)).build();
    PriceAssumptions prices =
        new PriceAssumptions(
            Map.of(Service.PRIMARY_CARE, price("150.00"), Service.HOSPICE, price("900.00")));

    Estimate estimate =
        estimated(
            engine.estimate(
                plan,
                new UsageProfile(Map.of(Service.PRIMARY_CARE, 1, Service.HOSPICE, 2)),
                CoverageTier.SELF,
                prices));

    assertThat(estimate.complete()).isFalse();
    assertThat(estimate.noRule()).containsExactly(Service.HOSPICE);
    assertThat(estimate.lines())
        .singleElement()
        .extracting(EstimateLine::service)
        .isEqualTo(Service.PRIMARY_CARE);
  }

  @Test
  void returnedCollectionsAreUnmodifiable() {
    ValidatedPlan plan = plan().rule(Service.PRIMARY_CARE, copay("30.00", false)).build();
    PriceAssumptions prices = new PriceAssumptions(Map.of(Service.PRIMARY_CARE, price("150.00")));

    Estimate estimate =
        estimated(
            engine.estimate(
                plan,
                new UsageProfile(Map.of(Service.PRIMARY_CARE, 1, Service.HOSPICE, 1)),
                CoverageTier.SELF,
                new PriceAssumptions(
                    Map.of(
                        Service.PRIMARY_CARE, price("150.00"), Service.HOSPICE, price("1.00")))));
    EstimateResult missing =
        engine.estimate(
            plan, new UsageProfile(Map.of(Service.HOSPICE, 1)), CoverageTier.SELF, prices);

    assertThatThrownBy(() -> estimate.lines().clear())
        .isInstanceOf(UnsupportedOperationException.class);
    assertThatThrownBy(() -> estimate.noRule().clear())
        .isInstanceOf(UnsupportedOperationException.class);
    assertThatThrownBy(() -> ((EstimateResult.MissingPrices) missing).services().clear())
        .isInstanceOf(UnsupportedOperationException.class);
  }

  @Test
  void sameInputsGiveEqualEstimates() {
    ValidatedPlan plan =
        plan()
            .limit(LimitKind.DEDUCTIBLE, "300.00")
            .rule(Service.IMAGING, coinsurance("0.2000", true))
            .build();
    UsageProfile usage = new UsageProfile(Map.of(Service.IMAGING, 4));
    PriceAssumptions prices = new PriceAssumptions(Map.of(Service.IMAGING, price("333.33")));

    EstimateResult first = engine.estimate(plan, usage, CoverageTier.SELF, prices);
    EstimateResult second = engine.estimate(plan, usage, CoverageTier.SELF, prices);

    assertThat(first).isEqualTo(second);
  }

  @Test
  void nullArgumentsAreRejectedWithAFixedMessage() {
    ValidatedPlan plan = plan().build();
    UsageProfile usage = new UsageProfile(Map.of());
    PriceAssumptions prices = new PriceAssumptions(Map.of());

    assertThatThrownBy(() -> engine.estimate(null, usage, CoverageTier.SELF, prices))
        .isInstanceOf(EngineInputException.class)
        .hasMessage("plan must not be null");
    assertThatThrownBy(() -> engine.estimate(plan, null, CoverageTier.SELF, prices))
        .isInstanceOf(EngineInputException.class)
        .hasMessage("usage must not be null");
    assertThatThrownBy(() -> engine.estimate(plan, usage, null, prices))
        .isInstanceOf(EngineInputException.class)
        .hasMessage("tier must not be null");
    assertThatThrownBy(() -> engine.estimate(plan, usage, CoverageTier.SELF, null))
        .isInstanceOf(EngineInputException.class)
        .hasMessage("prices must not be null");
  }
}
