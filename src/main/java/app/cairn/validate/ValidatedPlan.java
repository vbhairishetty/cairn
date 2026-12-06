package app.cairn.validate;

import app.cairn.common.CoverageScenario;
import app.cairn.common.LimitKind;
import app.cairn.common.LimitTier;
import app.cairn.common.Money;
import app.cairn.common.Network;
import app.cairn.common.PlanKind;
import app.cairn.common.Service;
import app.cairn.common.SourceRef;
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * A plan that passed validation, the only plan form the engine reads. It is immutable; its
 * collections iterate in one canonical order (enum ordinals), so equal inputs give equal plans.
 */
public final class ValidatedPlan {

  private static final Comparator<RuleEntry> RULE_ORDER =
      Comparator.comparing(RuleEntry::service).thenComparing(RuleEntry::network);
  private static final Comparator<LimitEntry> LIMIT_ORDER =
      Comparator.comparing(LimitEntry::kind)
          .thenComparing(LimitEntry::tier)
          .thenComparing(LimitEntry::network);
  private static final Comparator<CoverageExample> EXAMPLE_ORDER =
      Comparator.comparing(CoverageExample::scenario);
  private static final Set<Service> DENTAL_SERVICES =
      EnumSet.of(Service.DENTAL_PREVENTIVE, Service.DENTAL_BASIC, Service.DENTAL_MAJOR);
  private static final Set<Service> VISION_SERVICES =
      EnumSet.of(Service.VISION_EXAM, Service.VISION_LENSES);

  private record RuleKey(Service service, Network network) {}

  private record LimitKey(LimitKind kind, LimitTier tier, Network network) {}

  private final UUID planId;
  private final PlanKind kind;
  private final List<LimitEntry> limits;
  private final List<RuleEntry> rules;
  private final Set<Service> notPrinted;
  private final Premiums premiums;
  private final Money employerHsaContribution;
  private final SourceRef hsaSource;
  private final List<CoverageExample> coverageExamples;
  private final DeductibleTreatment deductibleTreatment;
  private final Map<RuleKey, CostRule> ruleIndex;
  private final Map<LimitKey, PlanLimit> limitIndex;
  private final Map<CoverageScenario, CoverageExample> exampleIndex;

  private ValidatedPlan(
      UUID planId,
      PlanKind kind,
      List<LimitEntry> limits,
      List<RuleEntry> rules,
      List<Service> notPrinted,
      Premiums premiums,
      Money employerHsaContribution,
      SourceRef hsaSource,
      List<CoverageExample> coverageExamples,
      DeductibleTreatment deductibleTreatment) {
    this.planId = planId;
    this.kind = kind;
    this.limits = limits.stream().sorted(LIMIT_ORDER).toList();
    this.rules = rules.stream().sorted(RULE_ORDER).toList();
    EnumSet<Service> notPrintedCopy = EnumSet.noneOf(Service.class);
    notPrintedCopy.addAll(notPrinted);
    this.notPrinted = Collections.unmodifiableSet(notPrintedCopy);
    this.premiums = premiums;
    this.employerHsaContribution = employerHsaContribution;
    this.hsaSource = hsaSource;
    this.coverageExamples = coverageExamples.stream().sorted(EXAMPLE_ORDER).toList();
    this.deductibleTreatment = deductibleTreatment;
    this.ruleIndex = indexRules(this.rules);
    this.limitIndex = indexLimits(this.limits);
    this.exampleIndex = indexExamples(this.coverageExamples);
  }

  /**
   * Builds a validated plan from already validated parts and returns it. When no employer HSA
   * contribution was entered, pass {@code Money.zero()} with {@code SourceRef.Assumption("no
   * employer HSA contribution entered", "Cairn default")}; when no copay exemption is known, pass
   * {@link DeductibleTreatment#NONE}.
   *
   * @throws ValidationException if an argument or element is null, the HSA contribution is outside
   *     0.00 to 9,999,999.99, a limit, rule or coverage-example key repeats, a service is both not
   *     printed and ruled, a rule's service belongs to another plan kind, a pharmacy limit is on a
   *     non-medical plan, or a deductible is unlimited
   */
  public static ValidatedPlan of(
      UUID planId,
      PlanKind kind,
      List<LimitEntry> limits,
      List<RuleEntry> rules,
      Set<Service> notPrinted,
      Premiums premiums,
      Money employerHsaContribution,
      SourceRef hsaSource,
      List<CoverageExample> coverageExamples,
      DeductibleTreatment deductibleTreatment) {
    // Collections are copied before they are checked, so the checks and the plan see one snapshot.
    Checks.notNull(planId, "planId");
    Checks.notNull(kind, "kind");
    List<LimitEntry> limitsCopy = Checks.copyWithoutNulls(limits, "limits");
    List<RuleEntry> rulesCopy = Checks.copyWithoutNulls(rules, "rules");
    List<Service> notPrintedCopy = Checks.copyWithoutNulls(notPrinted, "notPrinted");
    Checks.notNull(premiums, "premiums");
    Checks.amount(employerHsaContribution, "employerHsaContribution");
    Checks.notNull(hsaSource, "hsaSource");
    List<CoverageExample> examplesCopy =
        Checks.copyWithoutNulls(coverageExamples, "coverageExamples");
    Checks.notNull(deductibleTreatment, "deductibleTreatment");
    ValidatedPlan plan =
        new ValidatedPlan(
            planId,
            kind,
            limitsCopy,
            rulesCopy,
            notPrintedCopy,
            premiums,
            employerHsaContribution,
            hsaSource,
            examplesCopy,
            deductibleTreatment);
    plan.checkLimits();
    plan.checkRules();
    if (plan.exampleIndex.size() != plan.coverageExamples.size()) {
      throw new ValidationException("coverageExamples must not repeat a scenario");
    }
    return plan;
  }

  private void checkLimits() {
    if (limitIndex.size() != limits.size()) {
      throw new ValidationException("limits must not repeat a kind, tier and network");
    }
    for (LimitEntry entry : limits) {
      boolean deductible =
          entry.kind() == LimitKind.DEDUCTIBLE || entry.kind() == LimitKind.RX_DEDUCTIBLE;
      if (deductible && entry.limit() instanceof PlanLimit.Unlimited) {
        throw new ValidationException("limits must not hold an unlimited deductible");
      }
      boolean pharmacy =
          entry.kind() == LimitKind.RX_DEDUCTIBLE || entry.kind() == LimitKind.RX_OOP_MAX;
      if (pharmacy && kind != PlanKind.MEDICAL) {
        throw new ValidationException("limits must hold pharmacy limits only on a medical plan");
      }
    }
  }

  private void checkRules() {
    if (ruleIndex.size() != rules.size()) {
      throw new ValidationException("rules must not repeat a service and network");
    }
    for (RuleEntry entry : rules) {
      if (notPrinted.contains(entry.service())) {
        throw new ValidationException("notPrinted must not hold a service that has a rule");
      }
      if (kindOf(entry.service()) != kind) {
        throw new ValidationException("rules must hold only services of the plan's kind");
      }
    }
  }

  // Design section 5: the dental and vision rows appear only on dental and vision plans.
  private static PlanKind kindOf(Service service) {
    if (DENTAL_SERVICES.contains(service)) {
      return PlanKind.DENTAL;
    }
    if (VISION_SERVICES.contains(service)) {
      return PlanKind.VISION;
    }
    return PlanKind.MEDICAL;
  }

  private static Map<RuleKey, CostRule> indexRules(List<RuleEntry> rules) {
    Map<RuleKey, CostRule> index = new HashMap<>();
    rules.forEach(e -> index.put(new RuleKey(e.service(), e.network()), e.rule()));
    return Map.copyOf(index);
  }

  private static Map<LimitKey, PlanLimit> indexLimits(List<LimitEntry> limits) {
    Map<LimitKey, PlanLimit> index = new HashMap<>();
    limits.forEach(e -> index.put(new LimitKey(e.kind(), e.tier(), e.network()), e.limit()));
    return Map.copyOf(index);
  }

  private static Map<CoverageScenario, CoverageExample> indexExamples(
      List<CoverageExample> examples) {
    Map<CoverageScenario, CoverageExample> index = new HashMap<>();
    examples.forEach(e -> index.put(e.scenario(), e));
    return Map.copyOf(index);
  }

  /** Returns the id of the plan. */
  public UUID planId() {
    return planId;
  }

  /** Returns whether this is a medical, dental or vision plan. */
  public PlanKind kind() {
    return kind;
  }

  /** Returns the cost rule for the service and network, or empty when absent or null. */
  public Optional<CostRule> rule(Service service, Network network) {
    return Optional.ofNullable(ruleIndex.get(new RuleKey(service, network)));
  }

  /** Returns the limit for the exact kind, tier and network, or empty when absent or null. */
  public Optional<PlanLimit> limit(LimitKind kind, LimitTier tier, Network network) {
    return Optional.ofNullable(limitIndex.get(new LimitKey(kind, tier, network)));
  }

  /** Returns the printed amounts of a coverage example, or empty when absent or null. */
  public Optional<CoverageExample> coverageExample(CoverageScenario scenario) {
    // Map.copyOf rejects a null key on lookup, so null is answered here like the other lookups.
    return scenario == null ? Optional.empty() : Optional.ofNullable(exampleIndex.get(scenario));
  }

  /** Returns the services the SBC does not print, unmodifiable and in service order. */
  public Set<Service> notPrinted() {
    return notPrinted;
  }

  /** Returns the employee's premiums, or which premium fields are missing. */
  public Premiums premiums() {
    return premiums;
  }

  /**
   * Returns the yearly employer HSA contribution; {@code Money.zero()} when none was entered, with
   * the "no employer HSA contribution entered" Cairn default as its source.
   */
  public Money employerHsaContribution() {
    return employerHsaContribution;
  }

  /** Returns where the employer HSA contribution came from. */
  public SourceRef hsaSource() {
    return hsaSource;
  }

  /** Returns whether the plan exempts copays from the deductible, and where that came from. */
  public DeductibleTreatment deductibleTreatment() {
    return deductibleTreatment;
  }

  /** Returns the cost rules, unmodifiable, ordered by service and then network. */
  public List<RuleEntry> rules() {
    return rules;
  }

  /** Returns the limits, unmodifiable, ordered by kind, then tier, then network. */
  public List<LimitEntry> limits() {
    return limits;
  }

  /** Returns the printed coverage examples, unmodifiable, ordered by scenario. */
  public List<CoverageExample> coverageExamples() {
    return coverageExamples;
  }

  /** Returns true when the other object is a plan with equal parts. */
  @Override
  public boolean equals(Object other) {
    return other instanceof ValidatedPlan that
        && planId.equals(that.planId)
        && kind == that.kind
        && limits.equals(that.limits)
        && rules.equals(that.rules)
        && notPrinted.equals(that.notPrinted)
        && premiums.equals(that.premiums)
        && employerHsaContribution.equals(that.employerHsaContribution)
        && hsaSource.equals(that.hsaSource)
        && coverageExamples.equals(that.coverageExamples)
        && deductibleTreatment.equals(that.deductibleTreatment);
  }

  /** Returns a hash code consistent with {@link #equals}. */
  @Override
  public int hashCode() {
    return Objects.hash(
        planId,
        kind,
        limits,
        rules,
        notPrinted,
        premiums,
        employerHsaContribution,
        hsaSource,
        coverageExamples,
        deductibleTreatment);
  }

  /** Returns the kind, counts and flags only, never amounts or rates (TM-08). */
  @Override
  public String toString() {
    return "ValidatedPlan[kind="
        + kind.code()
        + ", limits="
        + limits.size()
        + ", rules="
        + rules.size()
        + ", notPrinted="
        + notPrinted.size()
        + ", coverageExamples="
        + coverageExamples.size()
        + ", premiums="
        + premiums.getClass().getSimpleName()
        + ", copaysExemptFromDeductible="
        + deductibleTreatment.copaysExemptFromDeductible()
        + "]";
  }
}
