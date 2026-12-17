package app.cairn.engine;

import static app.cairn.engine.EngineFixtures.HSA_SOURCE;
import static app.cairn.engine.EngineFixtures.PLAN_ID;
import static app.cairn.engine.EngineFixtures.PREMIUM_SOURCE;
import static app.cairn.engine.EngineFixtures.money;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import app.cairn.common.CoverageTier;
import app.cairn.common.LimitKind;
import app.cairn.common.LimitTier;
import app.cairn.common.Network;
import app.cairn.common.PlanKind;
import app.cairn.common.SourceRef;
import app.cairn.validate.DeductibleTreatment;
import app.cairn.validate.LimitEntry;
import app.cairn.validate.PlanLimit;
import app.cairn.validate.Premiums;
import app.cairn.validate.ValidatedPlan;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;

/** Criterion 3: the not-simulated worst case, its precedence and its source list. */
class WorstCaseTest {

  private static final SourceRef MEDICAL_CELL =
      new SourceRef.DocumentCell(UUID.fromString("00000000-0000-0000-0000-0000000000c4"));
  private static final SourceRef PHARMACY_CELL =
      new SourceRef.DocumentCell(UUID.fromString("00000000-0000-0000-0000-0000000000c5"));
  private static final SourceRef FAMILY_CELL =
      new SourceRef.DocumentCell(UUID.fromString("00000000-0000-0000-0000-0000000000c6"));
  private static final Premiums PREMIUMS_2400 =
      new Premiums.Known(money("200.00"), 12, PREMIUM_SOURCE);
  private static final UsageProfile NO_USAGE = new UsageProfile(Map.of());
  private static final PriceAssumptions NO_PRICES = new PriceAssumptions(Map.of());

  private final CostEngine engine = new CostEngine();

  private static LimitEntry medical(String amount) {
    return amount(
        LimitKind.OOP_MAX, LimitTier.INDIVIDUAL, Network.IN_NETWORK, amount, MEDICAL_CELL);
  }

  private static LimitEntry pharmacy(String amount) {
    return amount(
        LimitKind.RX_OOP_MAX, LimitTier.INDIVIDUAL, Network.IN_NETWORK, amount, PHARMACY_CELL);
  }

  private static LimitEntry amount(
      LimitKind kind, LimitTier tier, Network network, String amount, SourceRef source) {
    return new LimitEntry(kind, tier, network, new PlanLimit.Amount(money(amount), source));
  }

  private static LimitEntry unlimited(LimitKind kind) {
    return new LimitEntry(
        kind, LimitTier.INDIVIDUAL, Network.IN_NETWORK, new PlanLimit.Unlimited(MEDICAL_CELL));
  }

  private static ValidatedPlan plan(Premiums premiums, String hsa, LimitEntry... limits) {
    return ValidatedPlan.of(
        PLAN_ID,
        PlanKind.MEDICAL,
        List.of(limits),
        List.of(),
        Set.of(),
        premiums,
        money(hsa),
        HSA_SOURCE,
        List.of(),
        DeductibleTreatment.NONE);
  }

  private WorstCase worst(ValidatedPlan plan, CoverageTier tier) {
    return engine.scenarios(plan, NO_USAGE, tier, NO_PRICES).worst();
  }

  private static WorstCase.Bounded bounded(WorstCase worst) {
    assertThat(worst).isInstanceOf(WorstCase.Bounded.class);
    return (WorstCase.Bounded) worst;
  }

  @Test
  void premiumsPlusMedicalPlusPharmacyMaximumMinusHsa() {
    ValidatedPlan plan = plan(PREMIUMS_2400, "500.00", medical("6000.00"), pharmacy("1500.00"));

    WorstCase.Bounded worst = bounded(worst(plan, CoverageTier.SELF));

    assertThat(worst.total()).isEqualByComparingTo(money("9400.00"));
    assertThat(worst.source())
        .isEqualTo(
            new SourceRef.Computed(
                List.of(PREMIUM_SOURCE, MEDICAL_CELL, PHARMACY_CELL, HSA_SOURCE)));
  }

  @Test
  void withoutAPharmacyMaximumTheSourceListLeavesItOut() {
    ValidatedPlan plan = plan(PREMIUMS_2400, "500.00", medical("6000.00"));

    WorstCase.Bounded worst = bounded(worst(plan, CoverageTier.SELF));

    assertThat(worst.total()).isEqualByComparingTo(money("7900.00"));
    assertThat(worst.source())
        .isEqualTo(new SourceRef.Computed(List.of(PREMIUM_SOURCE, MEDICAL_CELL, HSA_SOURCE)));
  }

  @Test
  void anUnlimitedPharmacyMaximumGivesNoMaximum() {
    ValidatedPlan plan =
        plan(PREMIUMS_2400, "500.00", medical("6000.00"), unlimited(LimitKind.RX_OOP_MAX));

    assertThat(worst(plan, CoverageTier.SELF)).isEqualTo(new WorstCase.NoMaximum());
  }

  @Test
  void anAbsentMedicalMaximumGivesNoMaximum() {
    ValidatedPlan plan = plan(PREMIUMS_2400, "500.00", pharmacy("1500.00"));

    assertThat(worst(plan, CoverageTier.SELF)).isEqualTo(new WorstCase.NoMaximum());
  }

  @Test
  void anUnlimitedMedicalMaximumGivesNoMaximum() {
    ValidatedPlan plan =
        plan(PREMIUMS_2400, "500.00", unlimited(LimitKind.OOP_MAX), pharmacy("1500.00"));

    assertThat(worst(plan, CoverageTier.SELF)).isEqualTo(new WorstCase.NoMaximum());
  }

  @Test
  void anAbsentMedicalAndUnlimitedPharmacyMaximumGiveNoMaximum() {
    ValidatedPlan plan = plan(PREMIUMS_2400, "500.00", unlimited(LimitKind.RX_OOP_MAX));

    assertThat(worst(plan, CoverageTier.SELF)).isEqualTo(new WorstCase.NoMaximum());
  }

  @Test
  void anHsaLargerThanEverythingElseGivesANegativeTotalThatIsNotClamped() {
    ValidatedPlan plan =
        plan(new Premiums.Known(money("50.00"), 12, PREMIUM_SOURCE), "2000.00", medical("1000.00"));

    WorstCase.Bounded worst = bounded(worst(plan, CoverageTier.SELF));

    assertThat(worst.total()).isEqualByComparingTo(money("-400.00"));
  }

  @Test
  void theHsaSourceIsListedEvenWhenTheContributionIsZero() {
    ValidatedPlan plan = plan(PREMIUMS_2400, "0.00", medical("6000.00"));

    WorstCase.Bounded worst = bounded(worst(plan, CoverageTier.SELF));

    assertThat(worst.total()).isEqualByComparingTo(money("8400.00"));
    assertThat(worst.source())
        .isEqualTo(new SourceRef.Computed(List.of(PREMIUM_SOURCE, MEDICAL_CELL, HSA_SOURCE)));
  }

  @Test
  void missingPremiumsWinOverAnUnlimitedMaximum() {
    ValidatedPlan plan =
        plan(new Premiums.Missing(false, true), "0.00", unlimited(LimitKind.OOP_MAX));

    assertThat(worst(plan, CoverageTier.SELF)).isEqualTo(new WorstCase.NotComparable(false, true));
  }

  @Test
  void missingPremiumsWinOverBoundedMaximums() {
    ValidatedPlan plan =
        plan(new Premiums.Missing(true, true), "0.00", medical("6000.00"), pharmacy("1500.00"));

    assertThat(worst(plan, CoverageTier.SELF)).isEqualTo(new WorstCase.NotComparable(true, true));
  }

  @ParameterizedTest
  @EnumSource(
      value = Network.class,
      names = {"PREFERRED", "OUT_OF_NETWORK"})
  void theProfileNetworkIsIgnoredAndInNetworkLimitsAreUsed(Network network) {
    ValidatedPlan plan = plan(PREMIUMS_2400, "500.00", medical("6000.00"));
    UsageProfile usage = new UsageProfile(Map.of(), network);

    WorstCase worst = engine.scenarios(plan, usage, CoverageTier.SELF, NO_PRICES).worst();

    assertThat(bounded(worst).total()).isEqualByComparingTo(money("7900.00"));
  }

  @Test
  void limitsOfOtherNetworksAreNeverAFallback() {
    ValidatedPlan plan =
        plan(
            PREMIUMS_2400,
            "500.00",
            amount(
                LimitKind.OOP_MAX,
                LimitTier.INDIVIDUAL,
                Network.OUT_OF_NETWORK,
                "6000.00",
                MEDICAL_CELL),
            amount(
                LimitKind.OOP_MAX,
                LimitTier.INDIVIDUAL,
                Network.PREFERRED,
                "6000.00",
                MEDICAL_CELL));
    UsageProfile usage = new UsageProfile(Map.of(), Network.OUT_OF_NETWORK);

    WorstCase worst = engine.scenarios(plan, usage, CoverageTier.SELF, NO_PRICES).worst();

    assertThat(worst).isEqualTo(new WorstCase.NoMaximum());
  }

  @Test
  void aFamilyTierUsesTheFamilyMaximum() {
    ValidatedPlan plan =
        plan(
            PREMIUMS_2400,
            "0.00",
            medical("6000.00"),
            amount(
                LimitKind.OOP_MAX, LimitTier.FAMILY, Network.IN_NETWORK, "12000.00", FAMILY_CELL));

    WorstCase.Bounded worst = bounded(worst(plan, CoverageTier.SELF_SPOUSE));

    assertThat(worst.total()).isEqualByComparingTo(money("14400.00"));
    assertThat(worst.source())
        .isEqualTo(new SourceRef.Computed(List.of(PREMIUM_SOURCE, FAMILY_CELL, HSA_SOURCE)));
  }

  @Test
  void anIndividualMaximumIsNeverAFallbackForAFamilyTier() {
    ValidatedPlan plan = plan(PREMIUMS_2400, "0.00", medical("6000.00"), pharmacy("1500.00"));

    assertThat(worst(plan, CoverageTier.FAMILY)).isEqualTo(new WorstCase.NoMaximum());
  }

  @Test
  void anIndividualPharmacyMaximumIsNotAddedForAFamilyTier() {
    ValidatedPlan plan =
        plan(
            PREMIUMS_2400,
            "0.00",
            pharmacy("1500.00"),
            amount(
                LimitKind.OOP_MAX, LimitTier.FAMILY, Network.IN_NETWORK, "12000.00", FAMILY_CELL));

    WorstCase.Bounded worst = bounded(worst(plan, CoverageTier.SELF_CHILDREN));

    assertThat(worst.total()).isEqualByComparingTo(money("14400.00"));
  }

  @ParameterizedTest(name = "pharmacy maximum {0}, profile {1}")
  @CsvSource({
    "OUT_OF_NETWORK, IN_NETWORK",
    "PREFERRED, IN_NETWORK",
    "OUT_OF_NETWORK, OUT_OF_NETWORK",
    "PREFERRED, OUT_OF_NETWORK"
  })
  void pharmacyMaximumsOfOtherNetworksAreNeverAFallback(Network pharmacyNetwork, Network profile) {
    ValidatedPlan plan =
        plan(
            PREMIUMS_2400,
            "500.00",
            medical("6000.00"),
            amount(
                LimitKind.RX_OOP_MAX,
                LimitTier.INDIVIDUAL,
                pharmacyNetwork,
                "1500.00",
                PHARMACY_CELL));
    UsageProfile usage = new UsageProfile(Map.of(), profile);

    WorstCase worst = engine.scenarios(plan, usage, CoverageTier.SELF, NO_PRICES).worst();

    assertThat(bounded(worst).total()).isEqualByComparingTo(money("7900.00"));
  }

  @Test
  void aSelfTierNeverUsesFamilyMaximums() {
    ValidatedPlan familyMedicalOnly =
        plan(
            PREMIUMS_2400,
            "500.00",
            amount(
                LimitKind.OOP_MAX, LimitTier.FAMILY, Network.IN_NETWORK, "12000.00", FAMILY_CELL));
    ValidatedPlan familyPharmacyOnly =
        plan(
            PREMIUMS_2400,
            "500.00",
            medical("6000.00"),
            amount(
                LimitKind.RX_OOP_MAX,
                LimitTier.FAMILY,
                Network.IN_NETWORK,
                "3000.00",
                FAMILY_CELL));

    WorstCase noMedical = worst(familyMedicalOnly, CoverageTier.SELF);
    WorstCase.Bounded noPharmacy = bounded(worst(familyPharmacyOnly, CoverageTier.SELF));

    assertThat(noMedical).isEqualTo(new WorstCase.NoMaximum());
    assertThat(noPharmacy.total()).isEqualByComparingTo(money("7900.00"));
  }

  @Test
  void theLargestWorstCaseFitsMoney() {
    ValidatedPlan plan =
        plan(
            new Premiums.Known(money("9999999.99"), 52, PREMIUM_SOURCE),
            "0.00",
            medical("9999999.99"),
            pharmacy("9999999.99"));

    WorstCase.Bounded worst = bounded(worst(plan, CoverageTier.SELF));

    assertThat(worst.total()).isEqualByComparingTo(money("539999999.46"));
  }

  @Test
  void boundedRejectsNullComponents() {
    assertThatThrownBy(() -> new WorstCase.Bounded(null, MEDICAL_CELL))
        .isInstanceOf(EngineInputException.class)
        .hasMessage("total must not be null");
    assertThatThrownBy(() -> new WorstCase.Bounded(money("1.00"), null))
        .isInstanceOf(EngineInputException.class)
        .hasMessage("source must not be null");
  }
}
