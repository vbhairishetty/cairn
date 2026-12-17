package app.cairn.engine;

import app.cairn.common.Service;
import java.util.Collection;
import java.util.Collections;
import java.util.EnumSet;
import java.util.Set;

/** Argument checks with fixed messages that name the input and never its value (TM-08). */
final class Inputs {

  private Inputs() {}

  static <T> T notNull(T value, String name) {
    if (value == null) {
      throw new EngineInputException(name + " must not be null");
    }
    return value;
  }

  /** Returns an unmodifiable copy in service order. */
  static Set<Service> serviceSet(Collection<Service> services, String name) {
    notNull(services, name);
    EnumSet<Service> copy = EnumSet.noneOf(Service.class);
    for (Service service : services) {
      copy.add(notNull(service, name + " element"));
    }
    return Collections.unmodifiableSet(copy);
  }
}
