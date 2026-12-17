package app.cairn.engine;

import app.cairn.common.Service;
import java.util.Set;
import java.util.stream.Collectors;

/** The outcome of an estimate: a yearly cost, or why the plan cannot be estimated yet. */
public sealed interface EstimateResult {

  /**
   * The plan was estimated.
   *
   * @param estimate the yearly cost and its breakdown
   */
  record Estimated(Estimate estimate) implements EstimateResult {

    /** Checks that the estimate is present. */
    public Estimated {
      Inputs.notNull(estimate, "estimate");
    }

    /** Returns the kind only, never amounts (TM-08). */
    @Override
    public String toString() {
      return "Estimated[]";
    }
  }

  /**
   * A premium field is missing, so the plan cannot be compared.
   *
   * @param perPaycheckMissing whether {@code premium_per_paycheck} is missing
   * @param paychecksPerYearMissing whether {@code paychecks_per_year} is missing
   */
  record NotComparable(boolean perPaycheckMissing, boolean paychecksPerYearMissing)
      implements EstimateResult {

    /** Returns the two flags only; written out so a field added later is not printed. */
    @Override
    public String toString() {
      return "NotComparable[perPaycheckMissing="
          + perPaycheckMissing
          + ", paychecksPerYearMissing="
          + paychecksPerYearMissing
          + "]";
    }
  }

  /**
   * Services the usage profile uses but no price assumption covers.
   *
   * @param services the unpriced services, unmodifiable and in service order
   */
  record MissingPrices(Set<Service> services) implements EstimateResult {

    /** Copies the services into an unmodifiable set in service order. */
    public MissingPrices {
      services = Inputs.serviceSet(services, "services");
    }

    /** Returns the service codes only. */
    @Override
    public String toString() {
      return "MissingPrices[services="
          + services.stream().map(Service::code).collect(Collectors.joining(", ", "[", "]"))
          + "]";
    }
  }
}
