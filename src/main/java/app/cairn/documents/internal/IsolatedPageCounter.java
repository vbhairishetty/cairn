package app.cairn.documents.internal;

import app.cairn.documents.RejectionReason;
import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Counts pages in a separate Java process ({@link PdfInspectorMain}) whose heap is capped, so no
 * file, however it is written, can exhaust the application's memory. {@link DecodeBudget} runs
 * first as a fast filter, but the process is the boundary.
 *
 * <p>The command line holds only fixed values from the running JVM and configuration: the java
 * executable under {@code java.home}, the heap limit, this application's classpath, the main class,
 * the generated temporary file path, the page limit and the time limit. No shell runs, the
 * environment holds only a fixed locale (so a non-ASCII data directory path decodes), stdin is
 * closed, stderr is discarded, and at most 256 bytes of stdout are read. The child halts itself a
 * few seconds after the time limit, so it cannot outlive a parent that crashed or was killed.
 */
final class IsolatedPageCounter implements PdfInspector.PageCounter {

  /** Exit status of a JVM that ends through {@code -XX:+ExitOnOutOfMemoryError}. */
  static final int OUT_OF_MEMORY_EXIT = 3;

  /** Exit status of a child that halted itself at its deadline ({@link PdfInspectorMain}). */
  static final int DEADLINE_EXIT = PdfInspectorMain.DEADLINE_EXIT;

  // The only environment the child gets: options such as _JAVA_OPTIONS or JAVA_TOOL_OPTIONS in
  // the application's environment would otherwise override the child's heap limit.
  private static final Map<String, String> CHILD_ENVIRONMENT = Map.of("LANG", "C.UTF-8");

  private static final int MAX_OUTPUT = 256;
  private static final Pattern TEMP_NAME =
      Pattern.compile("upload-[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}\\.part");
  private static final Pattern ACCEPTED = Pattern.compile("accepted ([1-9][0-9]{0,4})");
  private static final String LAUNCHER =
      "org.springframework.boot.loader.launch.PropertiesLauncher";

  private final Path dataDir;
  private final long maxHeapBytes;
  private final long maxDecodedBytes;
  private final Duration timeout;
  private final Consumer<ProcessHandle> onStart;
  private final Path javaHome;

  IsolatedPageCounter(DocumentsProperties properties) {
    this(
        properties.dataDir(),
        properties.inspectorMaxHeap().toBytes(),
        properties.maxDecodedBytes().toBytes(),
        properties.parseTimeout(),
        handle -> {});
  }

  /** {@code onStart} sees each started process; tests use it to check the process is gone. */
  IsolatedPageCounter(
      Path dataDir,
      long maxHeapBytes,
      long maxDecodedBytes,
      Duration timeout,
      Consumer<ProcessHandle> onStart) {
    this(
        dataDir,
        maxHeapBytes,
        maxDecodedBytes,
        timeout,
        onStart,
        Path.of(System.getProperty("java.home")));
  }

  /** Tests only: a {@code javaHome} other than the running JVM's, to check a failed start. */
  IsolatedPageCounter(
      Path dataDir,
      long maxHeapBytes,
      long maxDecodedBytes,
      Duration timeout,
      Consumer<ProcessHandle> onStart,
      Path javaHome) {
    this.dataDir = dataDir.toAbsolutePath().normalize();
    this.maxHeapBytes = maxHeapBytes;
    this.maxDecodedBytes = maxDecodedBytes;
    this.timeout = Objects.requireNonNull(timeout, "timeout");
    this.onStart = Objects.requireNonNull(onStart, "onStart");
    this.javaHome = Objects.requireNonNull(javaHome, "javaHome");
  }

  @Override
  public PdfInspection count(Path file, int maxPages) throws IOException, InterruptedException {
    // The file is at most the upload limit (10 MB), so reading it whole is bounded.
    if (DecodeBudget.exceeds(Files.readAllBytes(file), maxDecodedBytes)) {
      return new PdfInspection.Refused(RejectionReason.DECOMPRESSION_LIMIT);
    }
    return countInChild(file, maxPages);
  }

  /**
   * The command for one file. Refuses any path that is not a generated temporary upload directly in
   * the data directory, so nothing a client sent can reach the command line.
   */
  List<String> command(Path file, int maxPages) {
    Path normalized = file.toAbsolutePath().normalize();
    if (!dataDir.equals(normalized.getParent())
        || !TEMP_NAME.matcher(normalized.getFileName().toString()).matches()) {
      throw new IllegalArgumentException("not a generated temporary upload");
    }
    List<String> command = new ArrayList<>();
    command.add(javaHome.resolve("bin").resolve("java").toString());
    command.add("-Xmx" + maxHeapBytes);
    command.add("-XX:+ExitOnOutOfMemoryError");
    // JVM warnings would otherwise share stdout with the result line.
    command.add("-XX:+DisplayVMOutputToStderr");
    command.add("-XX:+UseSerialGC");
    command.add("-XX:TieredStopAtLevel=1");
    command.add("-Djava.awt.headless=true");
    if (runsFromExecutableJar()) {
      // Classes sit nested inside the jar; Spring Boot's launcher loads them and runs the main.
      command.add("-Dloader.main=" + PdfInspectorMain.class.getName());
      command.add("-cp");
      command.add(System.getProperty("java.class.path"));
      command.add(LAUNCHER);
    } else {
      command.add("-cp");
      command.add(System.getProperty("java.class.path"));
      command.add(PdfInspectorMain.class.getName());
    }
    command.add(normalized.toString());
    command.add(Integer.toString(maxPages));
    command.add(Long.toString(timeout.toMillis()));
    return command;
  }

  /** The process to start for one file: the fixed command, the fixed environment, no stderr. */
  ProcessBuilder processBuilder(Path file, int maxPages) {
    ProcessBuilder builder = new ProcessBuilder(command(file, maxPages));
    builder.environment().clear();
    builder.environment().putAll(CHILD_ENVIRONMENT);
    builder.redirectError(ProcessBuilder.Redirect.DISCARD);
    return builder;
  }

  /** Maps the process's exit and output to a result; anything unexpected is a failure. */
  static PdfInspection parse(int exitCode, String output, int maxPages) {
    if (exitCode == OUT_OF_MEMORY_EXIT) {
      return new PdfInspection.Refused(RejectionReason.DECOMPRESSION_LIMIT);
    }
    if (exitCode == DEADLINE_EXIT) {
      return new PdfInspection.Refused(RejectionReason.PARSE_TIMEOUT);
    }
    if (exitCode != 0) {
      throw new InspectorFailedException(exitCode);
    }
    String line = output.strip();
    Matcher accepted = ACCEPTED.matcher(line);
    if (accepted.matches() && Integer.parseInt(accepted.group(1)) <= maxPages) {
      return new PdfInspection.Accepted(Integer.parseInt(accepted.group(1)));
    }
    return switch (line) {
      case "too_many_pages" -> new PdfInspection.Refused(RejectionReason.TOO_MANY_PAGES);
      case "encrypted_pdf" -> new PdfInspection.Refused(RejectionReason.ENCRYPTED_PDF);
      case "not_a_pdf" -> new PdfInspection.Refused(RejectionReason.NOT_A_PDF);
      default -> throw new InspectorFailedException(exitCode);
    };
  }

  /** Runs only the inspector process, without the fast first filter; tests call it directly. */
  PdfInspection countInChild(Path file, int maxPages) throws IOException, InterruptedException {
    Process process;
    try {
      process = processBuilder(file, maxPages).start();
    } catch (IOException e) {
      // No process (a missing java, a process limit) says nothing about the file.
      throw new InspectorFailedException();
    }
    try {
      onStart.accept(process.toHandle());
      process.getOutputStream().close();
      int exitCode = process.waitFor();
      try (InputStream out = process.getInputStream()) {
        return parse(
            exitCode, new String(out.readNBytes(MAX_OUTPUT), StandardCharsets.US_ASCII), maxPages);
      }
    } finally {
      // On a timeout the caller interrupts this thread: kill the process and wait for it to go,
      // so a live parse always means a live process.
      stop(process);
    }
  }

  private static void stop(Process process) {
    if (!process.isAlive()) {
      return;
    }
    process.destroyForcibly();
    boolean interrupted = false;
    while (process.isAlive()) {
      try {
        process.waitFor(10, TimeUnit.SECONDS);
      } catch (InterruptedException e) {
        interrupted = true;
      }
    }
    if (interrupted) {
      Thread.currentThread().interrupt();
    }
  }

  private static boolean runsFromExecutableJar() {
    URL location = PdfInspectorMain.class.getProtectionDomain().getCodeSource().getLocation();
    return location != null && location.toString().contains("nested:");
  }
}
