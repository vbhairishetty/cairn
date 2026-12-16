package app.cairn.validate;

import static app.cairn.validate.PlanFixtures.ABOVE_MAX_AMOUNT;
import static app.cairn.validate.PlanFixtures.CELL;
import static app.cairn.validate.PlanFixtures.KNOWN_PREMIUMS;
import static app.cairn.validate.PlanFixtures.MAX_AMOUNT;
import static app.cairn.validate.PlanFixtures.NEGATIVE_AMOUNT;
import static app.cairn.validate.PlanFixtures.NO_HSA_SOURCE;
import static app.cairn.validate.PlanFixtures.PLAN_ID;
import static app.cairn.validate.PlanFixtures.copay;
import static app.cairn.validate.PlanFixtures.example;
import static app.cairn.validate.PlanFixtures.limit;
import static app.cairn.validate.PlanFixtures.rule;
import static app.cairn.validate.PlanFixtures.unlimited;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import app.cairn.common.CoverageScenario;
import app.cairn.common.LimitKind;
import app.cairn.common.LimitTier;
import app.cairn.common.Money;
import app.cairn.common.Network;
import app.cairn.common.PlanKind;
import app.cairn.common.Service;
import app.cairn.common.SourceRef;
import java.util.AbstractList;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.Stream;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;

class ValidatedPlanTest {

  private static final LimitEntry DEDUCTIBLE_IN =
      limit(LimitKind.DEDUCTIBLE, LimitTier.INDIVIDUAL, Network.IN_NETWORK, "1500.00");
  private static final LimitEntry DEDUCTIBLE_FAMILY_IN =
      limit(LimitKind.DEDUCTIBLE, LimitTier.FAMILY, Network.IN_NETWORK, "3000.00");
  private static final LimitEntry OOP_IN =
      limit(LimitKind.OOP_MAX, LimitTier.INDIVIDUAL, Network.IN_NETWORK, "5000.00");
  private static final LimitEntry OOP_OUT_UNLIMITED =
      unlimited(LimitKind.OOP_MAX, LimitTier.INDIVIDUAL, Network.OUT_OF_NETWORK);
  private static final LimitEntry RX_DEDUCTIBLE_IN =
      limit(LimitKind.RX_DEDUCTIBLE, LimitTier.INDIVIDUAL, Network.IN_NETWORK, "250.00");
  private static final LimitEntry RX_OOP_IN =
      limit(LimitKind.RX_OOP_MAX, LimitTier.INDIVIDUAL, Network.IN_NETWORK, "1000.00");

  private static final RuleEntry PRIMARY_IN =
      rule(Service.PRIMARY_CARE, Network.IN_NETWORK, copay("30.00"));
  private static final RuleEntry PRIMARY_OUT =
      rule(Service.PRIMARY_CARE, Network.OUT_OF_NETWORK, new CostRule.NotCovered(CELL));
  private static final RuleEntry SPECIALIST_PREFERRED =
      rule(Service.SPECIALIST, Network.PREFERRED, copay("50.00"));
  private static final RuleEntry GENERIC_IN =
      rule(Service.GENERIC_RX, Network.IN_NETWORK, copay("10.00"));

  private static final CoverageExample BABY = example(CoverageScenario.HAVING_BABY);
  private static final CoverageExample FRACTURE = example(CoverageScenario.SIMPLE_FRACTURE);

  @Test
  void keepsTheScalarParts() {
    ValidatedPlan plan = medical(List.of(DEDUCTIBLE_IN), List.of(PRIMARY_IN));

    assertThat(plan.planId()).isEqualTo(PLAN_ID);
    assertThat(plan.kind()).isEqualTo(PlanKind.MEDICAL);
    assertThat(plan.premiums()).isEqualTo(KNOWN_PREMIUMS);
    assertThat(plan.deductibleTreatment()).isEqualTo(DeductibleTreatment.NONE);
  }

  @Test
  void keepsTheHsaContributionAndSourceItIsGiven() {
    ValidatedPlan plan = medical(List.of(), List.of());

    assertThat(plan.employerHsaContribution()).isEqualByComparingTo(Money.zero());
    assertThat(plan.hsaSource()).isEqualTo(NO_HSA_SOURCE);
  }

  @Test
  void keepsAnEnteredHsaContributionAndItsSource() {
    ValidatedPlan plan =
        ValidatedPlan.of(
            PLAN_ID,
            PlanKind.MEDICAL,
            List.of(),
            List.of(),
            Set.of(),
            KNOWN_PREMIUMS,
            MAX_AMOUNT,
            CELL,
            List.of(),
            DeductibleTreatment.NONE);

    assertThat(plan.employerHsaContribution()).isEqualByComparingTo(MAX_AMOUNT);
    assertThat(plan.hsaSource()).isEqualTo(CELL);
  }

  @Test
  void keepsADocumentedCopayExemption() {
    DeductibleTreatment exempt = new DeductibleTreatment(true, CELL);

    ValidatedPlan plan =
        ValidatedPlan.of(
            PLAN_ID,
            PlanKind.MEDICAL,
            List.of(),
            List.of(),
            Set.of(),
            new Premiums.Missing(true, false),
            Money.zero(),
            NO_HSA_SOURCE,
            List.of(),
            exempt);

    assertThat(plan.deductibleTreatment()).isEqualTo(exempt);
    assertThat(plan.premiums()).isEqualTo(new Premiums.Missing(true, false));
  }

  @Test
  void ruleLooksUpByServiceAndNetwork() {
    ValidatedPlan plan = medical(List.of(), List.of(PRIMARY_IN, PRIMARY_OUT, SPECIALIST_PREFERRED));

    assertThat(plan.rule(Service.PRIMARY_CARE, Network.IN_NETWORK)).contains(PRIMARY_IN.rule());
    assertThat(plan.rule(Service.PRIMARY_CARE, Network.OUT_OF_NETWORK))
        .contains(PRIMARY_OUT.rule());
    assertThat(plan.rule(Service.SPECIALIST, Network.PREFERRED))
        .contains(SPECIALIST_PREFERRED.rule());
  }

  @Test
  void ruleIsEmptyWhenAbsent() {
    ValidatedPlan plan = medical(List.of(), List.of(PRIMARY_IN));

    assertThat(plan.rule(Service.PRIMARY_CARE, Network.PREFERRED)).isEmpty();
    assertThat(plan.rule(Service.SPECIALIST, Network.IN_NETWORK)).isEmpty();
  }

  @Test
  void limitLooksUpByKindTierAndNetworkIncludingPharmacyKinds() {
    ValidatedPlan plan =
        medical(
            List.of(
                DEDUCTIBLE_IN,
                DEDUCTIBLE_FAMILY_IN,
                OOP_OUT_UNLIMITED,
                RX_DEDUCTIBLE_IN,
                RX_OOP_IN),
            List.of());

    assertThat(plan.limit(LimitKind.DEDUCTIBLE, LimitTier.INDIVIDUAL, Network.IN_NETWORK))
        .contains(DEDUCTIBLE_IN.limit());
    assertThat(plan.limit(LimitKind.DEDUCTIBLE, LimitTier.FAMILY, Network.IN_NETWORK))
        .contains(DEDUCTIBLE_FAMILY_IN.limit());
    assertThat(plan.limit(LimitKind.OOP_MAX, LimitTier.INDIVIDUAL, Network.OUT_OF_NETWORK))
        .contains(OOP_OUT_UNLIMITED.limit());
    assertThat(plan.limit(LimitKind.RX_DEDUCTIBLE, LimitTier.INDIVIDUAL, Network.IN_NETWORK))
        .contains(RX_DEDUCTIBLE_IN.limit());
    assertThat(plan.limit(LimitKind.RX_OOP_MAX, LimitTier.INDIVIDUAL, Network.IN_NETWORK))
        .contains(RX_OOP_IN.limit());
  }

  @Test
  void limitIsEmptyWhenAbsent() {
    ValidatedPlan plan = medical(List.of(DEDUCTIBLE_IN), List.of());

    assertThat(plan.limit(LimitKind.DEDUCTIBLE, LimitTier.FAMILY, Network.IN_NETWORK)).isEmpty();
    assertThat(plan.limit(LimitKind.DEDUCTIBLE, LimitTier.INDIVIDUAL, Network.PREFERRED)).isEmpty();
    assertThat(plan.limit(LimitKind.OOP_MAX, LimitTier.INDIVIDUAL, Network.IN_NETWORK)).isEmpty();
    assertThat(plan.limit(LimitKind.RX_DEDUCTIBLE, LimitTier.INDIVIDUAL, Network.IN_NETWORK))
        .isEmpty();
    assertThat(plan.limit(LimitKind.RX_OOP_MAX, LimitTier.INDIVIDUAL, Network.IN_NETWORK))
        .isEmpty();
  }

  @Test
  void coverageExampleLooksUpByScenarioAndIsEmptyWhenAbsent() {
    ValidatedPlan plan = withExamples(List.of(BABY, FRACTURE));

    assertThat(plan.coverageExample(CoverageScenario.HAVING_BABY)).contains(BABY);
    assertThat(plan.coverageExample(CoverageScenario.SIMPLE_FRACTURE)).contains(FRACTURE);
    assertThat(plan.coverageExample(CoverageScenario.MANAGING_DIABETES)).isEmpty();
  }

  @Test
  void anUnlimitedOutOfPocketMaximumIsAllowed() {
    ValidatedPlan plan = medical(List.of(OOP_OUT_UNLIMITED), List.of());

    assertThat(plan.limits()).containsExactly(OOP_OUT_UNLIMITED);
  }

  @Test
  void anUnlimitedPharmacyMaximumIsAllowed() {
    LimitEntry rxOopUnlimited =
        unlimited(LimitKind.RX_OOP_MAX, LimitTier.FAMILY, Network.IN_NETWORK);

    ValidatedPlan plan = medical(List.of(rxOopUnlimited), List.of());

    assertThat(plan.limits()).containsExactly(rxOopUnlimited);
  }

  @ParameterizedTest
  @EnumSource(
      value = LimitKind.class,
      names = {"DEDUCTIBLE", "RX_DEDUCTIBLE"})
  void rejectsAnUnlimitedDeductible(LimitKind kind) {
    LimitEntry entry = unlimited(kind, LimitTier.INDIVIDUAL, Network.IN_NETWORK);

    assertThatThrownBy(() -> medical(List.of(entry), List.of()))
        .isExactlyInstanceOf(ValidationException.class)
        .hasMessage("limits must not hold an unlimited deductible");
  }

  @Test
  void rejectsADuplicateLimit() {
    LimitEntry sameKey =
        limit(LimitKind.DEDUCTIBLE, LimitTier.INDIVIDUAL, Network.IN_NETWORK, "2000.00");

    assertThatThrownBy(() -> medical(List.of(DEDUCTIBLE_IN, sameKey), List.of()))
        .isExactlyInstanceOf(ValidationException.class)
        .hasMessage("limits must not repeat a kind, tier and network");
  }

  @Test
  void rejectsADuplicateRule() {
    RuleEntry sameKey = rule(Service.PRIMARY_CARE, Network.IN_NETWORK, copay("40.00"));

    assertThatThrownBy(() -> medical(List.of(), List.of(PRIMARY_IN, sameKey)))
        .isExactlyInstanceOf(ValidationException.class)
        .hasMessage("rules must not repeat a service and network");
  }

  @Test
  void rejectsADuplicateCoverageExampleScenario() {
    assertThatThrownBy(() -> withExamples(List.of(BABY, example(CoverageScenario.HAVING_BABY))))
        .isExactlyInstanceOf(ValidationException.class)
        .hasMessage("coverageExamples must not repeat a scenario");
  }

  @Test
  void rejectsAServiceThatIsBothNotPrintedAndRuled() {
    assertThatThrownBy(() ->
            ValidatedPlan.of(
                PLAN_ID,
                PlanKind.MEDICAL,
                List.of(),
                List.of(PRIMARY_IN),
                Set.of(Service.PRIMARY_CARE),
                KNOWN_PREMIUMS,
                Money.zero(),
                NO_HSA_SOURCE,
                List.of(),
                DeductibleTreatment.NONE))
        .isExactlyInstanceOf(ValidationException.class)
        .hasMessage("notPrinted must not hold a service that has a rule");
  }

  @ParameterizedTest(name = "{0} on {1}")
  @MethodSource("servicesOnTheWrongPlanKind")
  void rejectsARuleWhoseServiceBelongsToAnotherPlanKind(Service service, PlanKind kind) {
    RuleEntry entry = rule(service, Network.IN_NETWORK, copay("10.00"));

    assertThatThrownBy(() -> plan(kind, List.of(), List.of(entry)))
        .isExactlyInstanceOf(ValidationException.class)
        .hasMessage("rules must hold only services of the plan's kind");
  }

  @ParameterizedTest(name = "{0} on {1}")
  @MethodSource("servicesOnTheirPlanKind")
  void acceptsARuleWhoseServiceBelongsToThePlanKind(Service service, PlanKind kind) {
    RuleEntry entry = rule(service, Network.IN_NETWORK, copay("10.00"));

    ValidatedPlan plan = plan(kind, List.of(), List.of(entry));

    assertThat(plan.rule(service, Network.IN_NETWORK)).contains(entry.rule());
  }

  @ParameterizedTest(name = "{0} on {1}")
  @MethodSource("pharmacyLimitsOnNonMedicalPlans")
  void rejectsAPharmacyLimitOnANonMedicalPlan(LimitKind kind, PlanKind planKind) {
    LimitEntry entry = limit(kind, LimitTier.INDIVIDUAL, Network.IN_NETWORK, "100.00");

    assertThatThrownBy(() -> plan(planKind, List.of(entry), List.of()))
        .isExactlyInstanceOf(ValidationException.class)
        .hasMessage("limits must hold pharmacy limits only on a medical plan");
  }

  @ParameterizedTest
  @EnumSource(
      value = PlanKind.class,
      names = {"DENTAL", "VISION"})
  void nonMedicalPlansAcceptADeductibleAndMaximum(PlanKind kind) {
    ValidatedPlan plan = plan(kind, List.of(DEDUCTIBLE_IN, OOP_IN), List.of());

    assertThat(plan.limits()).containsExactly(DEDUCTIBLE_IN, OOP_IN);
  }

  @Test
  void rejectsAnHsaContributionBelowZero() {
    assertThatThrownBy(() -> withHsa(NEGATIVE_AMOUNT))
        .isExactlyInstanceOf(ValidationException.class)
        .hasMessage("employerHsaContribution must be between 0.00 and 9999999.99");
  }

  @Test
  void rejectsAnHsaContributionAboveTheMaximum() {
    assertThatThrownBy(() -> withHsa(ABOVE_MAX_AMOUNT))
        .isExactlyInstanceOf(ValidationException.class)
        .hasMessage("employerHsaContribution must be between 0.00 and 9999999.99");
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("nullArguments")
  void rejectsANullArgumentOrElementWithAFixedMessage(String message, ThrowingCallable of) {
    assertThatThrownBy(of).isExactlyInstanceOf(ValidationException.class).hasMessage(message);
  }

  @Test
  void entriesRejectNullParts() {
    assertThatThrownBy(() -> new LimitEntry(null, LimitTier.FAMILY, Network.IN_NETWORK, null))
        .isExactlyInstanceOf(ValidationException.class)
        .hasMessage("kind must not be null");
    assertThatThrownBy(() -> new LimitEntry(LimitKind.OOP_MAX, null, Network.IN_NETWORK, null))
        .isExactlyInstanceOf(ValidationException.class)
        .hasMessage("tier must not be null");
    assertThatThrownBy(() -> new LimitEntry(LimitKind.OOP_MAX, LimitTier.FAMILY, null, null))
        .isExactlyInstanceOf(ValidationException.class)
        .hasMessage("network must not be null");
    assertThatThrownBy(
            () -> new LimitEntry(LimitKind.OOP_MAX, LimitTier.FAMILY, Network.IN_NETWORK, null))
        .isExactlyInstanceOf(ValidationException.class)
        .hasMessage("limit must not be null");
    assertThatThrownBy(() -> new RuleEntry(null, Network.IN_NETWORK, copay("1.00")))
        .isExactlyInstanceOf(ValidationException.class)
        .hasMessage("service must not be null");
    assertThatThrownBy(() -> new RuleEntry(Service.SPECIALIST, null, copay("1.00")))
        .isExactlyInstanceOf(ValidationException.class)
        .hasMessage("network must not be null");
    assertThatThrownBy(() -> new RuleEntry(Service.SPECIALIST, Network.IN_NETWORK, null))
        .isExactlyInstanceOf(ValidationException.class)
        .hasMessage("rule must not be null");
  }

  @Test
  void planLimitsRejectInvalidParts() {
    assertThatThrownBy(() -> new PlanLimit.Amount(null, CELL))
        .isExactlyInstanceOf(ValidationException.class)
        .hasMessage("amount must not be null");
    assertThatThrownBy(() -> new PlanLimit.Amount(NEGATIVE_AMOUNT, CELL))
        .isExactlyInstanceOf(ValidationException.class)
        .hasMessage("amount must be between 0.00 and 9999999.99");
    assertThatThrownBy(() -> new PlanLimit.Amount(ABOVE_MAX_AMOUNT, CELL))
        .isExactlyInstanceOf(ValidationException.class)
        .hasMessage("amount must be between 0.00 and 9999999.99");
    assertThatThrownBy(() -> new PlanLimit.Amount(Money.zero(), null))
        .isExactlyInstanceOf(ValidationException.class)
        .hasMessage("source must not be null");
    assertThatThrownBy(() -> new PlanLimit.Unlimited(null))
        .isExactlyInstanceOf(ValidationException.class)
        .hasMessage("source must not be null");
  }

  @Test
  void planLimitAmountAcceptsTheBounds() {
    assertThat(new PlanLimit.Amount(Money.zero(), CELL).amount())
        .isEqualByComparingTo(Money.zero());
    assertThat(new PlanLimit.Amount(MAX_AMOUNT, CELL).amount()).isEqualByComparingTo(MAX_AMOUNT);
  }

  @Test
  void plansFromEqualInputsInAnyOrderAreEqualAndIterateCanonically() {
    ValidatedPlan forward =
        full(
            List.of(DEDUCTIBLE_IN, DEDUCTIBLE_FAMILY_IN, OOP_IN, OOP_OUT_UNLIMITED, RX_OOP_IN),
            List.of(PRIMARY_IN, PRIMARY_OUT, SPECIALIST_PREFERRED, GENERIC_IN),
            EnumSet.of(Service.ER_PHYSICIAN, Service.HOSPICE),
            List.of(BABY, FRACTURE));
    ValidatedPlan backward =
        full(
            List.of(RX_OOP_IN, OOP_OUT_UNLIMITED, OOP_IN, DEDUCTIBLE_FAMILY_IN, DEDUCTIBLE_IN),
            List.of(GENERIC_IN, SPECIALIST_PREFERRED, PRIMARY_OUT, PRIMARY_IN),
            new LinkedHashSet<>(List.of(Service.HOSPICE, Service.ER_PHYSICIAN)),
            List.of(FRACTURE, BABY));

    assertThat(backward).isEqualTo(forward);
    assertThat(backward.hashCode()).isEqualTo(forward.hashCode());
    assertThat(backward.rules())
        .containsExactly(PRIMARY_IN, PRIMARY_OUT, SPECIALIST_PREFERRED, GENERIC_IN);
    assertThat(backward.limits())
        .containsExactly(DEDUCTIBLE_IN, DEDUCTIBLE_FAMILY_IN, OOP_IN, OOP_OUT_UNLIMITED, RX_OOP_IN);
    assertThat(backward.notPrinted()).containsExactly(Service.ER_PHYSICIAN, Service.HOSPICE);
    assertThat(backward.coverageExamples()).containsExactly(BABY, FRACTURE);
  }

  @Test
  void canonicalOrderIsNetworkWithinServiceAndTierThenNetworkWithinKind() {
    RuleEntry primaryPreferred = rule(Service.PRIMARY_CARE, Network.PREFERRED, copay("20.00"));
    LimitEntry deductibleOut =
        limit(LimitKind.DEDUCTIBLE, LimitTier.INDIVIDUAL, Network.OUT_OF_NETWORK, "3000.00");

    ValidatedPlan plan =
        medical(
            List.of(DEDUCTIBLE_FAMILY_IN, deductibleOut, DEDUCTIBLE_IN),
            List.of(PRIMARY_OUT, SPECIALIST_PREFERRED, primaryPreferred, PRIMARY_IN));

    assertThat(plan.rules())
        .containsExactly(PRIMARY_IN, primaryPreferred, PRIMARY_OUT, SPECIALIST_PREFERRED);
    assertThat(plan.limits()).containsExactly(DEDUCTIBLE_IN, deductibleOut, DEDUCTIBLE_FAMILY_IN);
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("onePartChanged")
  void plansDifferWhenAnyOneArgumentDiffers(String argument, Supplier<ValidatedPlan> changed) {
    ValidatedPlan base = basePlan();

    ValidatedPlan other = changed.get();

    assertThat(other).isNotEqualTo(base);
    assertThat(base).isNotEqualTo(other);
    assertThat(other.hashCode()).isNotEqualTo(base.hashCode());
  }

  @Test
  void aPlanIsEqualToAnEqualPlanAndNothingElse() {
    ValidatedPlan base = basePlan();

    assertThat(basePlan()).isEqualTo(base).hasSameHashCodeAs(base);
    assertThat(base).isNotEqualTo(null).isNotEqualTo("plan");
  }

  @Test
  void lookupsReturnEmptyForANullArgument() {
    ValidatedPlan plan = full(List.of(DEDUCTIBLE_IN), List.of(PRIMARY_IN), Set.of(), List.of(BABY));

    assertThat(plan.rule(null, Network.IN_NETWORK)).isEmpty();
    assertThat(plan.rule(Service.PRIMARY_CARE, null)).isEmpty();
    assertThat(plan.limit(null, LimitTier.INDIVIDUAL, Network.IN_NETWORK)).isEmpty();
    assertThat(plan.limit(LimitKind.DEDUCTIBLE, null, Network.IN_NETWORK)).isEmpty();
    assertThat(plan.limit(LimitKind.DEDUCTIBLE, LimitTier.INDIVIDUAL, null)).isEmpty();
    assertThat(plan.coverageExample(null)).isEmpty();
  }

  @Test
  void changingTheCallersInputsAfterwardsChangesNothing() {
    List<LimitEntry> limits = new ArrayList<>(List.of(DEDUCTIBLE_IN));
    List<RuleEntry> rules = new ArrayList<>(List.of(PRIMARY_IN));
    Set<Service> notPrinted = new HashSet<>(Set.of(Service.HOSPICE));
    List<CoverageExample> examples = new ArrayList<>(List.of(BABY));
    ValidatedPlan plan = full(limits, rules, notPrinted, examples);

    limits.add(OOP_IN);
    rules.add(PRIMARY_OUT);
    notPrinted.add(Service.ER_PHYSICIAN);
    examples.add(FRACTURE);

    assertThat(plan.limits()).containsExactly(DEDUCTIBLE_IN);
    assertThat(plan.limit(LimitKind.OOP_MAX, LimitTier.INDIVIDUAL, Network.IN_NETWORK)).isEmpty();
    assertThat(plan.rules()).containsExactly(PRIMARY_IN);
    assertThat(plan.rule(Service.PRIMARY_CARE, Network.OUT_OF_NETWORK)).isEmpty();
    assertThat(plan.notPrinted()).containsExactly(Service.HOSPICE);
    assertThat(plan.coverageExamples()).containsExactly(BABY);
    assertThat(plan.coverageExample(CoverageScenario.SIMPLE_FRACTURE)).isEmpty();
  }

  @Test
  void exposedCollectionsAreUnmodifiable() {
    ValidatedPlan plan =
        full(List.of(DEDUCTIBLE_IN), List.of(PRIMARY_IN), Set.of(Service.HOSPICE), List.of(BABY));

    assertThatThrownBy(() -> plan.limits().add(OOP_IN))
        .isInstanceOf(UnsupportedOperationException.class);
    assertThatThrownBy(() -> plan.rules().add(PRIMARY_OUT))
        .isInstanceOf(UnsupportedOperationException.class);
    assertThatThrownBy(() -> plan.notPrinted().add(Service.ER_PHYSICIAN))
        .isInstanceOf(UnsupportedOperationException.class);
    assertThatThrownBy(() -> plan.coverageExamples().add(FRACTURE))
        .isInstanceOf(UnsupportedOperationException.class);
  }

  @Test
  void aListThatShowsANullOnlyWhenCopiedIsRejectedWithTheFixedMessage() {
    List<LimitEntry> twoFaced =
        new TwoFacedList<>(List.of(DEDUCTIBLE_IN), Arrays.asList(DEDUCTIBLE_IN, null), false);

    assertThatThrownBy(() -> medical(twoFaced, List.of()))
        .isExactlyInstanceOf(ValidationException.class)
        .hasMessage("limits must not contain null");
  }

  @Test
  void aCollectionThatThrowsNullPointerWhenCopiedIsRejectedWithTheFixedMessage() {
    List<RuleEntry> throwing = new TwoFacedList<>(List.of(PRIMARY_IN), List.of(PRIMARY_IN), true);

    assertThatThrownBy(() -> medical(List.of(), throwing))
        .isExactlyInstanceOf(ValidationException.class)
        .hasMessage("rules must not contain null")
        .hasNoCause();
  }

  @Test
  void anEmptyNotPrintedSetIsAccepted() {
    ValidatedPlan plan = full(List.of(), List.of(), Set.of(), List.of());

    assertThat(plan.notPrinted()).isEmpty();
  }

  /**
   * A hostile list: iterating it shows one set of elements, while copying it (toArray, stream, get)
   * shows another or throws, so a check on the iteration and a copy made later can disagree.
   */
  private static final class TwoFacedList<T> extends AbstractList<T> {

    private final List<T> iterated;
    private final List<T> copied;
    private final boolean copyThrows;

    TwoFacedList(List<T> iterated, List<T> copied, boolean copyThrows) {
      this.iterated = iterated;
      this.copied = copied;
      this.copyThrows = copyThrows;
    }

    @Override
    public Iterator<T> iterator() {
      return iterated.iterator();
    }

    @Override
    public Object[] toArray() {
      if (copyThrows) {
        throw new NullPointerException("thrown while copying");
      }
      return copied.toArray();
    }

    @Override
    public T get(int index) {
      return copied.get(index);
    }

    @Override
    public int size() {
      return copied.size();
    }

    @Override
    public Stream<T> stream() {
      return copied.stream();
    }
  }

  static Stream<Arguments> servicesOnTheWrongPlanKind() {
    return Stream.of(
        Arguments.of(Service.DENTAL_PREVENTIVE, PlanKind.MEDICAL),
        Arguments.of(Service.DENTAL_BASIC, PlanKind.MEDICAL),
        Arguments.of(Service.DENTAL_MAJOR, PlanKind.VISION),
        Arguments.of(Service.VISION_EXAM, PlanKind.MEDICAL),
        Arguments.of(Service.VISION_LENSES, PlanKind.DENTAL),
        Arguments.of(Service.PRIMARY_CARE, PlanKind.DENTAL),
        Arguments.of(Service.CHILD_DENTAL_CHECKUP, PlanKind.DENTAL),
        Arguments.of(Service.CHILD_EYE_EXAM, PlanKind.VISION),
        Arguments.of(Service.GENERIC_RX, PlanKind.VISION));
  }

  static Stream<Arguments> servicesOnTheirPlanKind() {
    return Stream.concat(
        Arrays.stream(Service.values())
            .filter(s -> !s.code().startsWith("dental_") && !s.code().startsWith("vision_"))
            .map(s -> Arguments.of(s, PlanKind.MEDICAL)),
        Stream.of(
            Arguments.of(Service.DENTAL_PREVENTIVE, PlanKind.DENTAL),
            Arguments.of(Service.DENTAL_BASIC, PlanKind.DENTAL),
            Arguments.of(Service.DENTAL_MAJOR, PlanKind.DENTAL),
            Arguments.of(Service.VISION_EXAM, PlanKind.VISION),
            Arguments.of(Service.VISION_LENSES, PlanKind.VISION)));
  }

  static Stream<Arguments> pharmacyLimitsOnNonMedicalPlans() {
    return Stream.of(
        Arguments.of(LimitKind.RX_DEDUCTIBLE, PlanKind.DENTAL),
        Arguments.of(LimitKind.RX_DEDUCTIBLE, PlanKind.VISION),
        Arguments.of(LimitKind.RX_OOP_MAX, PlanKind.DENTAL),
        Arguments.of(LimitKind.RX_OOP_MAX, PlanKind.VISION));
  }

  // The base plan has no rules, so it is valid as a medical, dental or vision plan.
  private static ValidatedPlan basePlan() {
    return build(
        PLAN_ID,
        PlanKind.MEDICAL,
        List.of(DEDUCTIBLE_IN),
        List.of(),
        Set.of(Service.HOSPICE),
        KNOWN_PREMIUMS,
        Money.zero(),
        NO_HSA_SOURCE,
        List.of(BABY),
        DeductibleTreatment.NONE);
  }

  static Stream<Arguments> onePartChanged() {
    UUID otherId = UUID.fromString("00000000-0000-0000-0000-0000000000bb");
    List<LimitEntry> limits = List.of(DEDUCTIBLE_IN);
    Set<Service> notPrinted = Set.of(Service.HOSPICE);
    List<CoverageExample> examples = List.of(BABY);
    DeductibleTreatment none = DeductibleTreatment.NONE;
    return Stream.of(
        changed(
            "planId",
            () ->
                build(
                    otherId,
                    PlanKind.MEDICAL,
                    limits,
                    List.of(),
                    notPrinted,
                    KNOWN_PREMIUMS,
                    Money.zero(),
                    NO_HSA_SOURCE,
                    examples,
                    none)),
        changed(
            "kind",
            () ->
                build(
                    PLAN_ID,
                    PlanKind.DENTAL,
                    limits,
                    List.of(),
                    notPrinted,
                    KNOWN_PREMIUMS,
                    Money.zero(),
                    NO_HSA_SOURCE,
                    examples,
                    none)),
        changed(
            "limits",
            () ->
                build(
                    PLAN_ID,
                    PlanKind.MEDICAL,
                    List.of(OOP_IN),
                    List.of(),
                    notPrinted,
                    KNOWN_PREMIUMS,
                    Money.zero(),
                    NO_HSA_SOURCE,
                    examples,
                    none)),
        changed(
            "rules",
            () ->
                build(
                    PLAN_ID,
                    PlanKind.MEDICAL,
                    limits,
                    List.of(PRIMARY_IN),
                    notPrinted,
                    KNOWN_PREMIUMS,
                    Money.zero(),
                    NO_HSA_SOURCE,
                    examples,
                    none)),
        changed(
            "notPrinted",
            () ->
                build(
                    PLAN_ID,
                    PlanKind.MEDICAL,
                    limits,
                    List.of(),
                    Set.of(Service.ER_PHYSICIAN),
                    KNOWN_PREMIUMS,
                    Money.zero(),
                    NO_HSA_SOURCE,
                    examples,
                    none)),
        changed(
            "premiums",
            () ->
                build(
                    PLAN_ID,
                    PlanKind.MEDICAL,
                    limits,
                    List.of(),
                    notPrinted,
                    new Premiums.Missing(true, true),
                    Money.zero(),
                    NO_HSA_SOURCE,
                    examples,
                    none)),
        changed(
            "employerHsaContribution",
            () ->
                build(
                    PLAN_ID,
                    PlanKind.MEDICAL,
                    limits,
                    List.of(),
                    notPrinted,
                    KNOWN_PREMIUMS,
                    Money.of("1.00"),
                    NO_HSA_SOURCE,
                    examples,
                    none)),
        changed(
            "hsaSource",
            () ->
                build(
                    PLAN_ID,
                    PlanKind.MEDICAL,
                    limits,
                    List.of(),
                    notPrinted,
                    KNOWN_PREMIUMS,
                    Money.zero(),
                    CELL,
                    examples,
                    none)),
        changed(
            "coverageExamples",
            () ->
                build(
                    PLAN_ID,
                    PlanKind.MEDICAL,
                    limits,
                    List.of(),
                    notPrinted,
                    KNOWN_PREMIUMS,
                    Money.zero(),
                    NO_HSA_SOURCE,
                    List.of(FRACTURE),
                    none)),
        changed(
            "deductibleTreatment",
            () ->
                build(
                    PLAN_ID,
                    PlanKind.MEDICAL,
                    limits,
                    List.of(),
                    notPrinted,
                    KNOWN_PREMIUMS,
                    Money.zero(),
                    NO_HSA_SOURCE,
                    examples,
                    new DeductibleTreatment(true, CELL))));
  }

  private static Arguments changed(String argument, Supplier<ValidatedPlan> plan) {
    return Arguments.of(argument, plan);
  }

  // Same order as ValidatedPlan.of; a short name keeps the ten cases above readable.
  private static ValidatedPlan build(
      UUID planId,
      PlanKind kind,
      List<LimitEntry> limits,
      List<RuleEntry> rules,
      Set<Service> notPrinted,
      Premiums premiums,
      Money hsa,
      SourceRef hsaSource,
      List<CoverageExample> examples,
      DeductibleTreatment treatment) {
    return ValidatedPlan.of(
        planId, kind, limits, rules, notPrinted, premiums, hsa, hsaSource, examples, treatment);
  }

  static Stream<Arguments> nullArguments() {
    List<LimitEntry> limitsWithNull = Arrays.asList(DEDUCTIBLE_IN, null);
    List<RuleEntry> rulesWithNull = Arrays.asList(PRIMARY_IN, null);
    Set<Service> notPrintedWithNull = new HashSet<>(Arrays.asList(Service.HOSPICE, null));
    List<CoverageExample> examplesWithNull = Arrays.asList(null, BABY);
    return Stream.of(
        nullCase(
            "planId must not be null",
            () -> of(null, PlanKind.MEDICAL, List.of(), List.of(), Set.of(), List.of())),
        nullCase(
            "kind must not be null",
            () -> of(PLAN_ID, null, List.of(), List.of(), Set.of(), List.of())),
        nullCase(
            "limits must not be null",
            () -> of(PLAN_ID, PlanKind.MEDICAL, null, List.of(), Set.of(), List.of())),
        nullCase(
            "limits must not contain null",
            () -> of(PLAN_ID, PlanKind.MEDICAL, limitsWithNull, List.of(), Set.of(), List.of())),
        nullCase(
            "rules must not be null",
            () -> of(PLAN_ID, PlanKind.MEDICAL, List.of(), null, Set.of(), List.of())),
        nullCase(
            "rules must not contain null",
            () -> of(PLAN_ID, PlanKind.MEDICAL, List.of(), rulesWithNull, Set.of(), List.of())),
        nullCase(
            "notPrinted must not be null",
            () -> of(PLAN_ID, PlanKind.MEDICAL, List.of(), List.of(), null, List.of())),
        nullCase(
            "notPrinted must not contain null",
            () ->
                of(PLAN_ID, PlanKind.MEDICAL, List.of(), List.of(), notPrintedWithNull, List.of())),
        nullCase(
            "coverageExamples must not be null",
            () -> of(PLAN_ID, PlanKind.MEDICAL, List.of(), List.of(), Set.of(), null)),
        nullCase(
            "coverageExamples must not contain null",
            () -> of(PLAN_ID, PlanKind.MEDICAL, List.of(), List.of(), Set.of(), examplesWithNull)),
        nullCase(
            "premiums must not be null",
            () ->
                ValidatedPlan.of(
                    PLAN_ID,
                    PlanKind.MEDICAL,
                    List.of(),
                    List.of(),
                    Set.of(),
                    null,
                    Money.zero(),
                    NO_HSA_SOURCE,
                    List.of(),
                    DeductibleTreatment.NONE)),
        nullCase(
            "employerHsaContribution must not be null",
            () ->
                ValidatedPlan.of(
                    PLAN_ID,
                    PlanKind.MEDICAL,
                    List.of(),
                    List.of(),
                    Set.of(),
                    KNOWN_PREMIUMS,
                    null,
                    NO_HSA_SOURCE,
                    List.of(),
                    DeductibleTreatment.NONE)),
        nullCase(
            "hsaSource must not be null",
            () ->
                ValidatedPlan.of(
                    PLAN_ID,
                    PlanKind.MEDICAL,
                    List.of(),
                    List.of(),
                    Set.of(),
                    KNOWN_PREMIUMS,
                    Money.zero(),
                    null,
                    List.of(),
                    DeductibleTreatment.NONE)),
        nullCase(
            "deductibleTreatment must not be null",
            () ->
                ValidatedPlan.of(
                    PLAN_ID,
                    PlanKind.MEDICAL,
                    List.of(),
                    List.of(),
                    Set.of(),
                    KNOWN_PREMIUMS,
                    Money.zero(),
                    NO_HSA_SOURCE,
                    List.of(),
                    null)));
  }

  private static Arguments nullCase(String message, ThrowingCallable of) {
    return Arguments.of(message, of);
  }

  private static ValidatedPlan of(
      UUID planId,
      PlanKind kind,
      List<LimitEntry> limits,
      List<RuleEntry> rules,
      Set<Service> notPrinted,
      List<CoverageExample> examples) {
    return ValidatedPlan.of(
        planId,
        kind,
        limits,
        rules,
        notPrinted,
        KNOWN_PREMIUMS,
        Money.zero(),
        NO_HSA_SOURCE,
        examples,
        DeductibleTreatment.NONE);
  }

  private static ValidatedPlan plan(PlanKind kind, List<LimitEntry> limits, List<RuleEntry> rules) {
    return of(PLAN_ID, kind, limits, rules, Set.of(), List.of());
  }

  private static ValidatedPlan medical(List<LimitEntry> limits, List<RuleEntry> rules) {
    return plan(PlanKind.MEDICAL, limits, rules);
  }

  private static ValidatedPlan withExamples(List<CoverageExample> examples) {
    return of(PLAN_ID, PlanKind.MEDICAL, List.of(), List.of(), Set.of(), examples);
  }

  private static ValidatedPlan full(
      List<LimitEntry> limits,
      List<RuleEntry> rules,
      Set<Service> notPrinted,
      List<CoverageExample> examples) {
    return of(PLAN_ID, PlanKind.MEDICAL, limits, rules, notPrinted, examples);
  }

  private static ValidatedPlan withHsa(Money hsa) {
    return ValidatedPlan.of(
        PLAN_ID,
        PlanKind.MEDICAL,
        List.of(),
        List.of(),
        Set.of(),
        KNOWN_PREMIUMS,
        hsa,
        CELL,
        List.of(),
        DeductibleTreatment.NONE);
  }
}
