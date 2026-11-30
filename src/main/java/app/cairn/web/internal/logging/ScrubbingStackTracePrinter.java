package app.cairn.web.internal.logging;

import java.io.IOException;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;
import org.springframework.boot.logging.StackTracePrinter;

/**
 * Prints exception class names and frames, never messages: an exception message can carry document
 * text or a personal value (TM-08).
 */
public class ScrubbingStackTracePrinter implements StackTracePrinter {

  @Override
  public void printStackTrace(Throwable throwable, Appendable out) throws IOException {
    print(throwable, "", out, Collections.newSetFromMap(new IdentityHashMap<>()));
  }

  private static void print(Throwable throwable, String prefix, Appendable out, Set<Throwable> seen)
      throws IOException {
    // Guards against cause cycles.
    if (!seen.add(throwable)) {
      return;
    }
    out.append(prefix).append(throwable.getClass().getName()).append('\n');
    for (StackTraceElement frame : throwable.getStackTrace()) {
      out.append("\tat ").append(frame.toString()).append('\n');
    }
    for (Throwable suppressed : throwable.getSuppressed()) {
      print(suppressed, "Suppressed: ", out, seen);
    }
    if (throwable.getCause() != null) {
      print(throwable.getCause(), "Caused by: ", out, seen);
    }
  }
}
