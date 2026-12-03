package app.cairn.extract.internal;

import app.cairn.documents.UploadLimits;
import app.cairn.jobs.JobErrorCode;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URL;
import java.nio.channels.Channels;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.PosixFilePermission;
import java.nio.file.attribute.PosixFilePermissions;
import java.nio.file.attribute.UserPrincipal;
import java.time.Duration;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The {@link CellExtractor}: PDFBox opens the document only in a separate Java process ({@link
 * TextExtractorMain}) whose heap, time and output are capped, never in the application (TM-01).
 *
 * <p>Each call copies the stream to a generated owner-only file in the work folder, starts the
 * child with a fixed command line (no shell, an environment of only {@code LANG=C.UTF-8}, the work
 * folder as working directory, stdin closed, stderr discarded), reads its stdout on a named thread
 * up to the output cap, waits for it up to the time limit, and parses the output strictly ({@link
 * ExtractorOutputParser}). Whatever happens, it then kills the child and waits for it, closes and
 * joins the reader, and deletes the copy, in that order.
 *
 * <p>The only exception it throws is {@link ExtractionFailedException}, which carries no text, no
 * file name and no cause (TM-08).
 */
final class IsolatedTextExtractor implements CellExtractor {

  /** Exit status of a JVM that ends through {@code -XX:+ExitOnOutOfMemoryError}. */
  static final int OUT_OF_MEMORY_EXIT = 3;

  /** Exit status of a child that halted itself at its deadline. */
  static final int DEADLINE_EXIT = TextExtractorMain.DEADLINE_EXIT;

  /** Name of the thread that reads the child's stdout. */
  static final String READER_THREAD = "extract-output-reader";

  /** Startup failure when the work folder cannot be made owner-only; names no path. */
  static final String WORK_DIR_UNUSABLE =
      "cairn.extract.work-dir must be a folder that can hold owner-only files";

  /** The cleanup steps, in the order they run; tests observe them. */
  enum CleanupStep {
    CHILD_STOPPED,
    READER_JOINED,
    DELETING_TEMP,
    TEMP_DELETED
  }

  /** Name of PDFBox's font cache, which the child keeps in the work folder. */
  static final String FONT_CACHE = ".pdfbox.cache";

  /** The only names of work files this extractor creates. */
  static final Pattern TEMP_NAME =
      Pattern.compile(
          "extract-[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}\\.part");

  private static final Logger log = LoggerFactory.getLogger(IsolatedTextExtractor.class);

  // Options such as _JAVA_OPTIONS or JAVA_TOOL_OPTIONS in the application's environment would
  // otherwise override the child's heap limit.
  private static final Map<String, String> CHILD_ENVIRONMENT = Map.of("LANG", "C.UTF-8");
  private static final String TEMP_PREFIX = "extract-";
  private static final String TEMP_SUFFIX = ".part";
  private static final String LAUNCHER =
      "org.springframework.boot.loader.launch.PropertiesLauncher";
  private static final Set<PosixFilePermission> OWNER_ONLY_FILE =
      PosixFilePermissions.fromString("rw-------");
  private static final Set<PosixFilePermission> OWNER_ONLY_FOLDER =
      PosixFilePermissions.fromString("rwx------");
  // After the child exits, the rest of its output is already in the pipe.
  private static final Duration DRAIN_WAIT = Duration.ofSeconds(5);
  private static final int COPY_BUFFER = 64 * 1024;

  private final Path workDir;
  private final long maxHeapBytes;
  private final int maxOutputBytes;
  private final Duration timeout;
  private final int maxPages;
  private final long maxInputBytes;
  private final String mainClass;
  private final Path javaHome;
  private final Consumer<ProcessHandle> onStart;
  private final Consumer<CleanupStep> onCleanup;
  private final List<String> extraJvmOptions;

  /** The application's extractor: the page and size limits are the upload limits. */
  IsolatedTextExtractor(ExtractProperties properties, UploadLimits limits) {
    this(
        properties,
        limits.maxPages(),
        limits.maxBytes(),
        TextExtractorMain.class.getName(),
        Path.of(System.getProperty("java.home")),
        handle -> {},
        step -> {});
  }

  /**
   * Tests only: another main class (a scripted child), another {@code java.home}, and hooks that
   * see each started process and each cleanup step. Nothing in configuration reaches it.
   */
  IsolatedTextExtractor(
      ExtractProperties properties,
      int maxPages,
      long maxInputBytes,
      String mainClass,
      Path javaHome,
      Consumer<ProcessHandle> onStart,
      Consumer<CleanupStep> onCleanup) {
    this(properties, maxPages, maxInputBytes, mainClass, javaHome, List.of(), onStart, onCleanup);
  }

  /**
   * Tests only: as above, plus JVM options placed after the fixed ones, so a test can give the
   * child its own {@code user.home}.
   */
  IsolatedTextExtractor(
      ExtractProperties properties,
      int maxPages,
      long maxInputBytes,
      String mainClass,
      Path javaHome,
      List<String> extraJvmOptions,
      Consumer<ProcessHandle> onStart,
      Consumer<CleanupStep> onCleanup) {
    this.extraJvmOptions = List.copyOf(extraJvmOptions);
    this.workDir = prepareWorkDir(properties.workDir());
    this.maxHeapBytes = properties.maxHeap().toBytes();
    this.maxOutputBytes = Math.toIntExact(properties.maxOutput().toBytes());
    this.timeout = Objects.requireNonNull(properties.parseTimeout(), "parseTimeout");
    this.maxPages = maxPages;
    this.maxInputBytes = maxInputBytes;
    this.mainClass = Objects.requireNonNull(mainClass, "mainClass");
    this.javaHome = Objects.requireNonNull(javaHome, "javaHome");
    this.onStart = Objects.requireNonNull(onStart, "onStart");
    this.onCleanup = Objects.requireNonNull(onCleanup, "onCleanup");
  }

  @Override
  public ExtractionResult extract(UUID documentId, InputStream pdf) {
    // A fresh name each call, so a timed-out call and its retry never share a file.
    Path temp = workDir.resolve(TEMP_PREFIX + UUID.randomUUID() + TEMP_SUFFIX);
    boolean created = false;
    try {
      created = createOwnerOnly(temp);
      copy(pdf, temp);
      return runChild(temp);
    } catch (ExtractionFailedException e) {
      throw e;
    } catch (IOException | RuntimeException e) {
      // Messages and causes may quote the document or name the file.
      throw new ExtractionFailedException();
    } finally {
      if (created) {
        onCleanup.accept(CleanupStep.DELETING_TEMP);
        delete(temp);
      }
      onCleanup.accept(CleanupStep.TEMP_DELETED);
    }
  }

  /**
   * Runs the child on a generated file already in the work folder and maps its exit and output to a
   * result. The caller deletes the file.
   */
  ExtractionResult runChild(Path temp) {
    ProcessBuilder builder = processBuilder(temp);
    Process process;
    try {
      process = builder.start();
    } catch (IOException e) {
      // No process (a missing java, a process limit) says nothing about the file.
      throw new ExtractionFailedException();
    }
    OutputReader reader =
        new OutputReader(process.getInputStream(), maxOutputBytes, process::destroyForcibly);
    Thread readerThread = new Thread(reader, READER_THREAD);
    readerThread.setDaemon(true);
    try {
      readerThread.start();
      onStart.accept(process.toHandle());
      process.getOutputStream().close();
      boolean exited = waitFor(process, timeout);
      if (exited) {
        joinFor(readerThread, DRAIN_WAIT);
      }
      return decide(
          exited, exited ? process.exitValue() : -1, reader.state(), reader.output(), maxPages);
    } catch (IOException e) {
      throw new ExtractionFailedException();
    } finally {
      stop(process);
      onCleanup.accept(CleanupStep.CHILD_STOPPED);
      closeQuietly(process.getInputStream());
      joinUninterruptibly(readerThread);
      onCleanup.accept(CleanupStep.READER_JOINED);
    }
  }

  /**
   * Maps how the child ended to a result. Precedence: the time limit, then exit 3 and 4, then the
   * output cap or a reader failure, then any other exit, then the output grammar.
   */
  static ExtractionResult decide(
      boolean exited, int exitCode, OutputReader.State state, byte[] output, int maxPages) {
    if (!exited) {
      return new ExtractionResult.Refused(JobErrorCode.PARSE_TIMEOUT);
    }
    if (exitCode == OUT_OF_MEMORY_EXIT) {
      return new ExtractionResult.Refused(JobErrorCode.DECOMPRESSION_LIMIT);
    }
    if (exitCode == DEADLINE_EXIT) {
      return new ExtractionResult.Refused(JobErrorCode.PARSE_TIMEOUT);
    }
    if (state != OutputReader.State.DONE || exitCode != 0) {
      throw new ExtractionFailedException();
    }
    return ExtractorOutputParser.parse(output, maxPages);
  }

  /**
   * The command for one file, in direct mode or through Spring Boot's launcher when the classes sit
   * nested in the executable jar. Refuses any path that is not a generated work file directly in
   * the work folder, so nothing a client sent can reach the command line.
   */
  List<String> command(Path file, boolean executableJar) {
    Path normalized = file.toAbsolutePath().normalize();
    if (!workDir.equals(normalized.getParent())
        || !TEMP_NAME.matcher(normalized.getFileName().toString()).matches()) {
      throw new IllegalArgumentException("not a generated work file");
    }
    String classPath = absoluteClassPath(System.getProperty("java.class.path"));
    List<String> command = new ArrayList<>();
    command.add(javaHome.resolve("bin").resolve("java").toString());
    command.add("-Xmx" + maxHeapBytes);
    command.add("-XX:+ExitOnOutOfMemoryError");
    // JVM warnings would otherwise share stdout with the cell lines.
    command.add("-XX:+DisplayVMOutputToStderr");
    command.add("-XX:+UseSerialGC");
    command.add("-XX:TieredStopAtLevel=1");
    command.add("-Djava.awt.headless=true");
    // PDFBox saves its list of system fonts here instead of in the user's home folder.
    command.add("-Dpdfbox.fontcache=" + workDir);
    command.addAll(extraJvmOptions);
    if (executableJar) {
      command.add("-Dloader.main=" + mainClass);
      command.add("-cp");
      command.add(classPath);
      command.add(LAUNCHER);
    } else {
      command.add("-cp");
      command.add(classPath);
      command.add(mainClass);
    }
    command.add(normalized.toString());
    command.add(Integer.toString(maxPages));
    command.add(Long.toString(timeout.toMillis()));
    return command;
  }

  /** The process for one file: the fixed command, folder and environment, and no stderr. */
  ProcessBuilder processBuilder(Path file) {
    ProcessBuilder builder = new ProcessBuilder(command(file, runsFromExecutableJar()));
    // The work folder holds no loader.properties, so the launcher reads none from elsewhere.
    builder.directory(workDir.toFile());
    builder.environment().clear();
    builder.environment().putAll(CHILD_ENVIRONMENT);
    builder.redirectError(ProcessBuilder.Redirect.DISCARD);
    return builder;
  }

  /**
   * Each class path entry made absolute against this process's working directory: under {@code java
   * -jar cairn.jar} the class path is the relative {@code cairn.jar}, and the child runs in the
   * work folder.
   */
  static String absoluteClassPath(String classPath) {
    List<String> entries = new ArrayList<>();
    for (String entry : classPath.split(Pattern.quote(File.pathSeparator), -1)) {
      entries.add(Path.of(entry).toAbsolutePath().normalize().toString());
    }
    return String.join(File.pathSeparator, entries);
  }

  private void copy(InputStream pdf, Path temp) throws IOException {
    try (OutputStream out =
        Channels.newOutputStream(
            Files.newByteChannel(
                temp, Set.of(StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS)))) {
      byte[] buffer = new byte[COPY_BUFFER];
      long copied = 0;
      int read;
      while ((read = pdf.read(buffer, 0, (int) Math.min(buffer.length, maxInputBytes + 1 - copied)))
          > 0) {
        out.write(buffer, 0, read);
        copied += read;
        if (copied > maxInputBytes) {
          throw new ExtractionFailedException();
        }
      }
    }
  }

  // CREATE_NEW with owner-only permissions in one step; fails if anything has the name.
  private static boolean createOwnerOnly(Path temp) throws IOException {
    Files.newByteChannel(
            temp,
            EnumSet.of(StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE),
            PosixFilePermissions.asFileAttribute(OWNER_ONLY_FILE))
        .close();
    return true;
  }

  private static void delete(Path temp) {
    try {
      Files.deleteIfExists(temp);
    } catch (IOException e) {
      // The name is generated, but the folder may name the user; the type is enough. Startup
      // removes the file.
      log.warn("could not delete extraction work file errorType={}", e.getClass().getSimpleName());
    }
  }

  private static boolean waitFor(Process process, Duration limit) {
    try {
      return process.waitFor(limit.toMillis(), TimeUnit.MILLISECONDS);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new ExtractionFailedException();
    }
  }

  private static void joinFor(Thread thread, Duration limit) {
    try {
      thread.join(limit);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new ExtractionFailedException();
    }
  }

  // Kills the child and waits until it is gone, so a returned call never leaves a live child.
  private static void stop(Process process) {
    if (!process.isAlive()) {
      return;
    }
    process.destroyForcibly();
    // Cleared while waiting, so a set flag does not turn the wait into a busy loop.
    boolean interrupted = Thread.interrupted();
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

  private static void joinUninterruptibly(Thread thread) {
    boolean interrupted = Thread.interrupted();
    while (thread.isAlive()) {
      try {
        thread.join(10_000);
      } catch (InterruptedException e) {
        interrupted = true;
      }
    }
    if (interrupted) {
      Thread.currentThread().interrupt();
    }
  }

  private static void closeQuietly(InputStream in) {
    try {
      in.close();
    } catch (IOException e) {
      // The child is gone; nothing more can be read or lost.
      log.debug("could not close extraction output errorType={}", e.getClass().getSimpleName());
    }
  }

  private static boolean runsFromExecutableJar() {
    URL location = TextExtractorMain.class.getProtectionDomain().getCodeSource().getLocation();
    return location != null && location.toString().contains("nested:");
  }

  /**
   * Creates the work folder owner-only, or makes an existing one owner-only if it is a real folder
   * owned by this process's user that holds only work files and the font cache, and proves an
   * owner-only file can be created in it. Any failure stops startup with a fixed message that names
   * no path.
   */
  static Path prepareWorkDir(Path configured) {
    Path dir = configured.toAbsolutePath().normalize();
    if (!FileSystems.getDefault().supportedFileAttributeViews().contains("posix")) {
      throw new IllegalStateException(WORK_DIR_UNUSABLE);
    }
    try {
      if (!Files.exists(dir, LinkOption.NOFOLLOW_LINKS)) {
        Files.createDirectory(dir, PosixFilePermissions.asFileAttribute(OWNER_ONLY_FOLDER));
      }
      if (!Files.isDirectory(dir, LinkOption.NOFOLLOW_LINKS) || holdsForeignEntries(dir)) {
        throw new IllegalStateException(WORK_DIR_UNUSABLE);
      }
      Path probe = dir.resolve(TEMP_PREFIX + UUID.randomUUID() + TEMP_SUFFIX);
      createOwnerOnly(probe);
      try {
        UserPrincipal processUser = Files.getOwner(probe, LinkOption.NOFOLLOW_LINKS);
        if (!processUser.equals(Files.getOwner(dir, LinkOption.NOFOLLOW_LINKS))
            || !OWNER_ONLY_FILE.equals(
                Files.getPosixFilePermissions(probe, LinkOption.NOFOLLOW_LINKS))) {
          throw new IllegalStateException(WORK_DIR_UNUSABLE);
        }
      } finally {
        Files.deleteIfExists(probe);
      }
      Files.setPosixFilePermissions(dir, OWNER_ONLY_FOLDER);
      if (!OWNER_ONLY_FOLDER.equals(
          Files.getPosixFilePermissions(dir, LinkOption.NOFOLLOW_LINKS))) {
        throw new IllegalStateException(WORK_DIR_UNUSABLE);
      }
      return dir;
    } catch (IOException | UnsupportedOperationException e) {
      // The cause is left out: its message holds the path.
      throw new IllegalStateException(WORK_DIR_UNUSABLE);
    }
  }

  // Anything but a regular generated work file or the font cache means the folder is shared or
  // misconfigured; Cairn does not change its permissions.
  private static boolean holdsForeignEntries(Path dir) throws IOException {
    try (Stream<Path> entries = Files.list(dir)) {
      return entries.anyMatch(entry -> {
        String name = entry.getFileName().toString();
        return !Files.isRegularFile(entry, LinkOption.NOFOLLOW_LINKS)
            || !(TEMP_NAME.matcher(name).matches() || name.equals(FONT_CACHE));
      });
    }
  }

  /**
   * Reads the child's stdout up to the cap plus one byte. On the cap or any failure it records a
   * fixed state (never a message) and kills the child, which wakes the waiting caller.
   */
  static final class OutputReader implements Runnable {

    /** What the reader ended with. Only {@code DONE} means the output is complete. */
    enum State {
      RUNNING,
      DONE,
      CAP_EXCEEDED,
      FAILED
    }

    private final InputStream in;
    private final int cap;
    private final Runnable stopChild;
    private final ByteArrayOutputStream output = new ByteArrayOutputStream();
    private volatile State state = State.RUNNING;

    OutputReader(InputStream in, int cap, Runnable stopChild) {
      this.in = in;
      this.cap = cap;
      this.stopChild = stopChild;
    }

    @Override
    public void run() {
      try {
        byte[] buffer = new byte[COPY_BUFFER];
        long total = 0;
        int read;
        while ((read = in.read(buffer, 0, (int) Math.min(buffer.length, cap + 1L - total))) > 0) {
          total += read;
          if (total > cap) {
            state = State.CAP_EXCEEDED;
            stopChild.run();
            return;
          }
          synchronized (output) {
            output.write(buffer, 0, read);
          }
        }
        state = State.DONE;
      } catch (Throwable t) {
        // Only the flag: the message could quote the output.
        state = State.FAILED;
        stopChild.run();
      }
    }

    State state() {
      return state;
    }

    byte[] output() {
      synchronized (output) {
        return output.toByteArray();
      }
    }
  }
}
