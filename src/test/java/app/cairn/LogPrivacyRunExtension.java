package app.cairn;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.extension.BeforeAllCallback;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.junit.jupiter.api.extension.ExtensionContext.Namespace;

/**
 * Captures everything the test JVM writes to the console and, when the engine run ends, fails the
 * run if any forbidden value appears (TM-08). It is auto-detected (junit-platform.properties and
 * META-INF/services), so Surefire and Failsafe both load it. The failure names values by name or
 * index, never the value.
 */
public class LogPrivacyRunExtension implements BeforeAllCallback {

  private static final Namespace NAMESPACE = Namespace.create(LogPrivacyRunExtension.class);

  @Override
  public void beforeAll(ExtensionContext context) {
    // The root store lives for the whole engine run and closes its resources at the end.
    context.getRoot().getStore(NAMESPACE).computeIfAbsent("capture", key -> new Capture());
  }

  private static final class Capture implements ExtensionContext.Store.CloseableResource {

    private final ByteArrayOutputStream captured = new ByteArrayOutputStream();
    private final PrintStream originalOut = System.out;
    private final PrintStream originalErr = System.err;

    Capture() {
      System.setOut(tee(originalOut));
      System.setErr(tee(originalErr));
    }

    @Override
    public void close() {
      System.setOut(originalOut);
      System.setErr(originalErr);
      List<String> offences;
      synchronized (captured) {
        offences = LogPrivacyScan.offences(captured.toString(StandardCharsets.UTF_8));
      }
      if (!offences.isEmpty()) {
        throw new IllegalStateException(
            "forbidden values found in the test run's console output (TM-08), by name: "
                + offences);
      }
    }

    private PrintStream tee(PrintStream target) {
      return new PrintStream(new TeeStream(target, captured), true, StandardCharsets.UTF_8);
    }
  }

  private static final class TeeStream extends OutputStream {
    private final OutputStream first;
    private final ByteArrayOutputStream second;

    TeeStream(OutputStream first, ByteArrayOutputStream second) {
      this.first = first;
      this.second = second;
    }

    @Override
    public void write(int b) throws IOException {
      first.write(b);
      synchronized (second) {
        second.write(b);
      }
    }

    @Override
    public void write(byte[] bytes, int offset, int length) throws IOException {
      first.write(bytes, offset, length);
      synchronized (second) {
        second.write(bytes, offset, length);
      }
    }

    @Override
    public void flush() throws IOException {
      first.flush();
    }
  }
}
