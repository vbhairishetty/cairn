package app.cairn.documents.internal;

import java.nio.file.Path;
import java.time.Duration;

/**
 * A stand-in for the application in tests that need a separate parent JVM: one with hostile
 * environment variables, or one that is killed while its inspector child runs.
 *
 * <p>Arguments: mode ({@code count} or {@code hold}), data directory, file, child heap in bytes,
 * time limit in milliseconds. {@code count} prints the result line, or {@code result
 * InspectorFailedException} when the child ended unexplained; {@code hold} prints {@code child
 * <pid>} once the child starts and then waits to be killed.
 */
public final class InspectorHelperMain {

  private InspectorHelperMain() {}

  public static void main(String[] args) throws Exception {
    String mode = args[0];
    Path dataDir = Path.of(args[1]);
    Path file = Path.of(args[2]);
    long heap = Long.parseLong(args[3]);
    Duration timeout = Duration.ofMillis(Long.parseLong(args[4]));
    IsolatedPageCounter counter =
        new IsolatedPageCounter(
            dataDir,
            heap,
            Long.MAX_VALUE,
            timeout,
            handle -> {
              if (mode.equals("hold")) {
                System.out.println("child " + handle.pid());
                System.out.flush();
              }
            });
    long start = System.nanoTime();
    String result;
    try {
      result = counter.countInChild(file, 50).toString();
    } catch (InspectorFailedException e) {
      // Reported as a result so the test can tell a leaked option from a missing line.
      result = "InspectorFailedException";
    }
    System.out.println(
        "result " + result + " ms=" + Duration.ofNanos(System.nanoTime() - start).toMillis());
    System.out.flush();
  }
}
