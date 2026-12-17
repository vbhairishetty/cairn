package app.cairn.engine;

import static app.cairn.engine.EngineFixtures.PREMIUM_SOURCE;
import static app.cairn.engine.EngineFixtures.PRICE_SOURCE;
import static app.cairn.engine.EngineFixtures.coinsurance;
import static app.cairn.engine.EngineFixtures.money;
import static app.cairn.engine.EngineFixtures.notCovered;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertTimeout;

import app.cairn.common.CoverageTier;
import app.cairn.common.Network;
import app.cairn.common.PlanKind;
import app.cairn.common.Service;
import app.cairn.engine.EngineFixtures.PlanBuilder;
import app.cairn.validate.Premiums;
import app.cairn.validate.ValidatedPlan;
import java.time.Duration;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** TM-16 (criterion 7): engine inputs are bounded so every sum fits {@code Money}. */
class EngineBoundsSecurityTest {

  private static final Set<Service> DENTAL_AND_VISION =
      EnumSet.of(
          Service.DENTAL_PREVENTIVE,
          Service.DENTAL_BASIC,
          Service.DENTAL_MAJOR,
          Service.VISION_EXAM,
          Service.VISION_LENSES);
  private static final Map<Service, Integer> MAX_COUNTS =
      Arrays.stream(Service.values())
          .collect(Collectors.toMap(Function.identity(), service -> 2001));
  private static final Map<Service, PriceAssumption> MAX_PRICES =
      Arrays.stream(Service.values())
          .collect(
              Collectors.toMap(
                  Function.identity(),
                  service -> new PriceAssumption(money("99999.99"), PRICE_SOURCE)));

  @ParameterizedTest
  @ValueSource(ints = {-1, 2002, Integer.MIN_VALUE, Integer.MAX_VALUE})
  void countsOutsideZeroToTwoThousandAndOneAreRejected(int count) {
    Map<Service, Integer> counts = Map.of(Service.PRIMARY_CARE, count);

    assertThatThrownBy(() -> new UsageProfile(counts))
        .isInstanceOf(EngineInputException.class)
        .hasMessage("counts must be between 0 and 2001");
  }

  @ParameterizedTest
  @ValueSource(ints = {0, 2001})
  void countsOnTheBoundsAreAccepted(int count) {
    UsageProfile usage = new UsageProfile(Map.of(Service.PRIMARY_CARE, count));

    assertThat(usage.counts()).containsEntry(Service.PRIMARY_CARE, count);
  }

  @Test
  void nullsInTheUsageProfileAreRejected() {
    Map<Service, Integer> nullKey = new HashMap<>();
    nullKey.put(null, 1);
    Map<Service, Integer> nullValue = new HashMap<>();
    nullValue.put(Service.PRIMARY_CARE, null);

    assertThatThrownBy(() -> new UsageProfile(null))
        .isInstanceOf(EngineInputException.class)
        .hasMessage("counts must not be null");
    assertThatThrownBy(() -> new UsageProfile(nullKey))
        .isInstanceOf(EngineInputException.class)
        .hasMessage("counts must not contain a null service");
    assertThatThrownBy(() -> new UsageProfile(nullValue))
        .isInstanceOf(EngineInputException.class)
        .hasMessage("counts must not contain a null count");
    assertThatThrownBy(() -> new UsageProfile(Map.of(), null))
        .isInstanceOf(EngineInputException.class)
        .hasMessage("network must not be null");
  }

  @Test
  void usageCountsAreCopiedIntoAnUnmodifiableEnumMap() {
    Map<Service, Integer> source = new HashMap<>();
    source.put(Service.SPECIALIST, 2);
    source.put(Service.PRIMARY_CARE, 1);

    UsageProfile usage = new UsageProfile(source);
    source.put(Service.IMAGING, 5);

    assertThat(usage.counts())
        .containsExactly(Map.entry(Service.PRIMARY_CARE, 1), Map.entry(Service.SPECIALIST, 2));
    assertThatThrownBy(() -> usage.counts().put(Service.IMAGING, 1))
        .isInstanceOf(UnsupportedOperationException.class);
  }

  @ParameterizedTest
  @ValueSource(strings = {"-0.01", "100000.00", "9999999999.99"})
  void pricesOutsideTheBoundsAreRejected(String price) {
    assertThatThrownBy(() -> new PriceAssumption(money(price), PRICE_SOURCE))
        .isInstanceOf(EngineInputException.class)
        .hasMessage("price must be between 0.00 and 99999.99");
  }

  @ParameterizedTest
  @ValueSource(strings = {"0.00", "99999.99"})
  void pricesOnTheBoundsAreAccepted(String price) {
    PriceAssumption assumption = new PriceAssumption(money(price), PRICE_SOURCE);

    assertThat(assumption.price()).isEqualByComparingTo(money(price));
  }

  @Test
  void nullsInPriceAssumptionsAreRejected() {
    PriceAssumption valid = new PriceAssumption(money("1.00"), PRICE_SOURCE);
    Map<Service, PriceAssumption> nullKey = new HashMap<>();
    nullKey.put(null, valid);
    Map<Service, PriceAssumption> nullValue = new HashMap<>();
    nullValue.put(Service.PRIMARY_CARE, null);

    assertThatThrownBy(() -> new PriceAssumption(null, PRICE_SOURCE))
        .isInstanceOf(EngineInputException.class)
        .hasMessage("price must not be null");
    assertThatThrownBy(() -> new PriceAssumption(money("1.00"), null))
        .isInstanceOf(EngineInputException.class)
        .hasMessage("source must not be null");
    assertThatThrownBy(() -> new PriceAssumptions(null))
        .isInstanceOf(EngineInputException.class)
        .hasMessage("prices must not be null");
    assertThatThrownBy(() -> new PriceAssumptions(nullKey))
        .isInstanceOf(EngineInputException.class)
        .hasMessage("prices must not contain a null service");
    assertThatThrownBy(() -> new PriceAssumptions(nullValue))
        .isInstanceOf(EngineInputException.class)
        .hasMessage("prices must not contain a null price");
  }

  @Test
  void priceAssumptionsAreCopiedIntoAnUnmodifiableEnumMap() {
    PriceAssumption valid = new PriceAssumption(money("1.00"), PRICE_SOURCE);
    Map<Service, PriceAssumption> source = new HashMap<>();
    source.put(Service.SPECIALIST, valid);

    PriceAssumptions prices = new PriceAssumptions(source);
    source.put(Service.IMAGING, valid);

    assertThat(prices.prices()).containsOnlyKeys(Service.SPECIALIST);
    assertThatThrownBy(() -> prices.prices().put(Service.IMAGING, valid))
        .isInstanceOf(UnsupportedOperationException.class);
  }

  @Test
  void largestInputsFitMoneyAndFinishQuickly() {
    PlanBuilder builder =
        EngineFixtures.plan().premiums(new Premiums.Known(money("9999999.99"), 52, PREMIUM_SOURCE));
    Arrays.stream(Service.values())
        .filter(service -> isMedical(service))
        .forEach(service -> builder.rule(service, Network.IN_NETWORK, notCovered()));
    ValidatedPlan plan = builder.build();

    Estimate estimate =
        assertTimeout(
            Duration.ofSeconds(5),
            () ->
                ((EstimateResult.Estimated)
                        new CostEngine()
                            .estimate(
                                plan,
                                new UsageProfile(MAX_COUNTS),
                                CoverageTier.FAMILY,
                                new PriceAssumptions(MAX_PRICES)))
                    .estimate());

    // 30 charged medical services (preventive is $0 in network) x 2,001 x 99,999.99, plus
    // 9,999,999.99 x 52 in premiums.
    assertThat(estimate.notCounted()).isEqualByComparingTo(money("6002999399.70"));
    assertThat(estimate.premiums()).isEqualByComparingTo(money("519999999.48"));
    assertThat(estimate.total()).isEqualByComparingTo(money("6522999399.18"));
    assertThat(estimate.lines()).hasSize(62_031);
    assertThat(estimate.noRule())
        .containsExactly(
            Service.DENTAL_PREVENTIVE,
            Service.DENTAL_BASIC,
            Service.DENTAL_MAJOR,
            Service.VISION_EXAM,
            Service.VISION_LENSES);
    assertThat(plan.kind()).isEqualTo(PlanKind.MEDICAL);
  }

  @Test
  void largestCountedSumFitsMoney() {
    PlanBuilder builder = EngineFixtures.plan();
    Arrays.stream(Service.values())
        .filter(service -> isMedical(service))
        .forEach(
            service -> builder.rule(service, Network.IN_NETWORK, coinsurance("1.0000", false)));
    ValidatedPlan plan = builder.build();

    EstimateResult result =
        new CostEngine()
            .estimate(
                plan,
                new UsageProfile(MAX_COUNTS),
                CoverageTier.SELF,
                new PriceAssumptions(MAX_PRICES));

    assertThat(((EstimateResult.Estimated) result).estimate().counted())
        .isEqualByComparingTo(money("6002999399.70"));
  }

  @Test
  void anExpectedCountOfOneThousandIsAcceptedAndHighIsComputed() {
    UsageProfile expected =
        new UsageProfile(
            Arrays.stream(Service.values())
                .collect(Collectors.toMap(Function.identity(), service -> 1000)));
    PlanBuilder builder =
        EngineFixtures.plan().premiums(new Premiums.Known(money("9999999.99"), 52, PREMIUM_SOURCE));
    Arrays.stream(Service.values())
        .filter(service -> isMedical(service))
        .forEach(service -> builder.rule(service, Network.IN_NETWORK, notCovered()));
    ValidatedPlan plan = builder.build();

    ScenarioSet set =
        assertTimeout(
            Duration.ofSeconds(5),
            () ->
                new CostEngine()
                    .scenarios(
                        plan, expected, CoverageTier.FAMILY, new PriceAssumptions(MAX_PRICES)));

    // HIGH: 28 charged services x 2,000 plus the two ER services x 2,001, each at 99,999.99.
    Estimate high = ((EstimateResult.Estimated) set.high()).estimate();
    assertThat(CostEngine.scenarioUsage(Scenario.HIGH, expected).counts())
        .containsEntry(Service.ER_FACILITY, 2001)
        .containsEntry(Service.ER_PHYSICIAN, 2001)
        .containsEntry(Service.PRIMARY_CARE, 2000);
    assertThat(high.notCounted()).isEqualByComparingTo(money("6000199399.98"));
    assertThat(high.total()).isEqualByComparingTo(money("6520199399.46"));
  }

  @Test
  void anExpectedCountOfOneThousandAndOneIsRejected() {
    UsageProfile expected = new UsageProfile(Map.of(Service.ER_FACILITY, 1001));
    ValidatedPlan plan = EngineFixtures.plan().build();
    PriceAssumptions prices = new PriceAssumptions(MAX_PRICES);

    assertThatThrownBy(() -> CostEngine.scenarioUsage(Scenario.HIGH, expected))
        .isInstanceOf(EngineInputException.class)
        .hasMessage("expected counts must be at most 1000");
    assertThatThrownBy(() -> new CostEngine().scenarios(plan, expected, CoverageTier.SELF, prices))
        .isInstanceOf(EngineInputException.class)
        .hasMessage("expected counts must be at most 1000");
  }

  private static boolean isMedical(Service service) {
    return !DENTAL_AND_VISION.contains(service);
  }
}
