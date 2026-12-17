package app.cairn.engine.internal;

import app.cairn.common.Money;
import app.cairn.common.Service;
import app.cairn.common.SourceRef;
import java.util.Objects;

/** One priced event for the calculator: a scenario use or, later, a CMS claim. */
public sealed interface CostEvent {

  /**
   * A service priced with its own rule.
   *
   * @param service the service
   * @param price the price
   * @param priceSource where the price came from
   */
  record Covered(Service service, Money price, SourceRef priceSource) implements CostEvent {

    /** Checks that every part is present. */
    public Covered {
      Objects.requireNonNull(service, "service must not be null");
      Objects.requireNonNull(price, "price must not be null");
      Objects.requireNonNull(priceSource, "priceSource must not be null");
    }

    /** Returns the service code only, never the price (TM-08). */
    @Override
    public String toString() {
      return "Covered[service=" + service.code() + "]";
    }
  }

  /**
   * A service priced with its own rule, whose line shows {@code ruleSource} instead of the rule's
   * source (an assumption such as the D8a emergency room merge).
   *
   * @param service the service whose rule prices the event
   * @param price the price
   * @param priceSource where the price came from
   * @param ruleSource the source the line shows for the rule
   */
  record CoveredAs(Service service, Money price, SourceRef priceSource, SourceRef ruleSource)
      implements CostEvent {

    /** Checks that every part is present. */
    public CoveredAs {
      Objects.requireNonNull(service, "service must not be null");
      Objects.requireNonNull(price, "price must not be null");
      Objects.requireNonNull(priceSource, "priceSource must not be null");
      Objects.requireNonNull(ruleSource, "ruleSource must not be null");
    }

    /** Returns the service code only, never the price (TM-08). */
    @Override
    public String toString() {
      return "CoveredAs[service=" + service.code() + "]";
    }
  }

  /**
   * An amount the plan excludes: added to the not-counted total and never capped.
   *
   * @param price the amount
   * @param priceSource where the amount came from
   */
  record Excluded(Money price, SourceRef priceSource) implements CostEvent {

    /** Checks that every part is present. */
    public Excluded {
      Objects.requireNonNull(price, "price must not be null");
      Objects.requireNonNull(priceSource, "priceSource must not be null");
    }

    /** Returns the kind only, never the price (TM-08). */
    @Override
    public String toString() {
      return "Excluded[]";
    }
  }
}
