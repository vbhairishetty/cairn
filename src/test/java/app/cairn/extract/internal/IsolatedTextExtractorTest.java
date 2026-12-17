package app.cairn.extract.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import app.cairn.extract.CellSection;
import app.cairn.extract.internal.ExtractTestPdfs.Page;
import app.cairn.extract.internal.ExtractTestPdfs.Text;
import app.cairn.extract.internal.IsolatedTextExtractor.OutputReader;
import app.cairn.jobs.JobErrorCode;
import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.util.unit.DataSize;

/** Criteria 4, 5, 6 and 8: the launcher, the temporary copy, the wait, the caps and cleanup. */
class IsolatedTextExtractorTest {

  private static final long TEN_MB = 10L * 1024 * 1024;
  private static final Duration LIMIT = Duration.ofSeconds(30);
  private static final String SCRIPTED = ScriptedChildMain.class.getName();

  @TempDir Path dataDir;

  private final List<ProcessHandle> started = new CopyOnWriteArrayList<>();
  private final List<String> cleanup = new CopyOnWriteArrayList<>();

  // ---- the command line ----

  @Test
  void commandHoldsOnlyFixedValuesInDirectMode() throws IOException {
    IsolatedTextExtractor extractor = extractor(TextExtractorMain.class.getName(), LIMIT);
    Path file = temp();

    List<String> command = extractor.command(file, false);

    assertThat(command)
        .containsExactly(
            Path.of(System.getProperty("java.home"), "bin", "java").toString(),
            "-Xmx" + DataSize.ofMegabytes(256).toBytes(),
            "-XX:+ExitOnOutOfMemoryError",
            "-XX:+DisplayVMOutputToStderr",
            "-XX:+UseSerialGC",
            "-XX:TieredStopAtLevel=1",
            "-Djava.awt.headless=true",
            "-Dpdfbox.fontcache=" + workDir(),
            "-cp",
            IsolatedTextExtractor.absoluteClassPath(System.getProperty("java.class.path")),
            TextExtractorMain.class.getName(),
            file.toString(),
            "50",
            "30000");
  }

  @Test
  void commandStartsTheMainThroughPropertiesLauncherInTheExecutableJar() throws IOException {
    IsolatedTextExtractor extractor = extractor(TextExtractorMain.class.getName(), LIMIT);
    Path file = temp();

    List<String> command = extractor.command(file, true);

    assertThat(command.subList(8, command.size()))
        .containsExactly(
            "-Dloader.main=" + TextExtractorMain.class.getName(),
            "-cp",
            IsolatedTextExtractor.absoluteClassPath(System.getProperty("java.class.path")),
            "org.springframework.boot.loader.launch.PropertiesLauncher",
            file.toString(),
            "50",
            "30000");
  }

  /** Under {@code java -jar cairn.jar} the class path is the relative {@code cairn.jar}. */
  @Test
  void everyClassPathEntryIsMadeAbsoluteAgainstTheParentsWorkingDirectory() {
    Path cwd = Path.of(System.getProperty("user.dir"));

    String absolute =
        IsolatedTextExtractor.absoluteClassPath(
            "cairn.jar" + File.pathSeparator + "lib/../x.jar" + File.pathSeparator + "/abs/y.jar");

    assertThat(absolute)
        .isEqualTo(
            cwd.resolve("cairn.jar")
                + File.pathSeparator
                + cwd.resolve("x.jar")
                + File.pathSeparator
                + Path.of("/abs/y.jar"));
  }

  @Test
  void processRunsInTheWorkFolderWithOnlyTheFixedLocaleAndNoStderr() throws IOException {
    IsolatedTextExtractor extractor = extractor(TextExtractorMain.class.getName(), LIMIT);
    Path file = temp();

    ProcessBuilder builder = extractor.processBuilder(file);

    assertThat(builder.environment()).containsExactly(Map.entry("LANG", "C.UTF-8"));
    assertThat(builder.directory().toPath()).isEqualTo(workDir());
    assertThat(builder.redirectError()).isEqualTo(ProcessBuilder.Redirect.DISCARD);
    assertThat(builder.command()).isEqualTo(extractor.command(file, false));
  }

  @Test
  void aFileOutsideTheWorkFolderIsNeverPassedToTheChild() throws IOException {
    IsolatedTextExtractor extractor = extractor(SCRIPTED, LIMIT);
    Path elsewhere =
        Files.write(dataDir.resolve("extract-" + UUID.randomUUID() + ".part"), new byte[1]);

    assertThatThrownBy(() -> extractor.command(elsewhere, false))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @ParameterizedTest
  @CsvSource({
    "Synthetic Person; rm -rf.pdf",
    "extract-1.part",
    "upload-00000000-0000-0000-0000-000000000000.part",
    "extract-00000000-0000-0000-0000-000000000000.part.pdf"
  })
  void aNameThatIsNotAGeneratedWorkFileIsNeverPassedToTheChild(String name) throws IOException {
    IsolatedTextExtractor extractor = extractor(SCRIPTED, LIMIT);
    Path file = Files.write(workDir().resolve(name), new byte[1]);

    assertThatThrownBy(() -> extractor.command(file, false))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageNotContaining("Synthetic");
  }

  // ---- what the real child process sees ----

  @Test
  void childRunsInTheWorkFolder() throws IOException {
    ExtractionResult result = run(SCRIPTED, LIMIT, "cwd");

    assertThat(texts(result)).containsExactly(workDir().toRealPath().toString());
  }

  /**
   * On macOS the java launcher adds JAVA_MAIN_CLASS_<pid> and the system adds
   * __CF_USER_TEXT_ENCODING inside the child; nothing else may appear.
   */
  @Test
  void childEnvironmentHoldsOnlyTheFixedLocale() {
    ExtractionResult result = run(SCRIPTED, LIMIT, "env");

    assertThat(texts(result).getFirst().split(","))
        .filteredOn(entry -> !entry.startsWith("JAVA_MAIN_CLASS_"))
        .filteredOn(entry -> !entry.startsWith("__CF_USER_TEXT_ENCODING="))
        .containsExactly("LANG=C.UTF-8");
  }

  @Test
  void childGetsTheTemporaryFileThePageLimitAndTheTimeLimit() {
    ExtractionResult result = run(SCRIPTED, LIMIT, "args");

    assertThat(texts(result).getFirst())
        .matches(
            "\\Q"
                + workDir()
                + File.separator
                + "\\Eextract-[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}"
                + "\\.part 50 30000");
  }

  @Test
  void childStdinIsClosed() {
    assertThat(texts(run(SCRIPTED, LIMIT, "stdin"))).containsExactly("stdin -1");
  }

  @Test
  void muchStderrOutputIsDiscardedWithoutBlockingTheChild() {
    ExtractionResult result = run(SCRIPTED, LIMIT, "stderr 4000000", "cell after stderr");

    assertThat(texts(result)).containsExactly("after stderr");
  }

  @Test
  void threeMegabytesOfOutputAreReadWithoutDeadlock() {
    // 20,000 lines of about 160 bytes each.
    assertThat(ScriptedChildMain.cell(1, 0, "a".repeat(100)).length() * 20_000L)
        .isGreaterThan(3_000_000L);

    ExtractionResult result = run(SCRIPTED, LIMIT, "cells 20000 100");

    assertThat(((ExtractionResult.Cells) result).cells()).hasSize(20_000);
  }

  /**
   * PDFBox logs while it rebuilds a broken cross-reference table. The child sends all of that
   * nowhere, so only the cell lines reach stdout and the parser accepts them.
   */
  @Test
  void aPdfThatMakesPdfboxLogStillGivesCellsBecauseTheChildIsSilenced() {
    byte[] pdf =
        ExtractTestPdfs.withBrokenXrefOffset(
            ExtractTestPdfs.pdf(
                Page.letter(new Text(20, 700, 8, "A".repeat(60))), ExtractTestPdfs.headingsPage()));

    ExtractionResult result =
        extractor(TextExtractorMain.class.getName(), LIMIT)
            .extract(UUID.randomUUID(), new ByteArrayInputStream(pdf));

    assertThat(texts(result))
        .containsExactly(
            "A".repeat(60), ExtractTestPdfs.HEADINGS.get(0), ExtractTestPdfs.HEADINGS.get(1));
  }

  /**
   * A non-embedded TrueType font makes PDFBox scan the system fonts and save its font cache. The
   * child gets a separate home folder, so the test can show the cache lands only in the work
   * folder.
   */
  @Test
  void theChildsFontCacheIsWrittenOnlyInTheWorkFolder() throws IOException {
    Path home = Files.createDirectory(dataDir.resolve("child-home"));
    IsolatedTextExtractor extractor =
        new IsolatedTextExtractor(
            properties(Duration.ofSeconds(110), DataSize.ofMegabytes(4)),
            50,
            TEN_MB,
            TextExtractorMain.class.getName(),
            Path.of(System.getProperty("java.home")),
            List.of("-Duser.home=" + home),
            started::add,
            step -> cleanup.add(step.name()));
    String line = "Synthetic line in a font that is not embedded in the file";

    ExtractionResult result =
        extractor.extract(
            UUID.randomUUID(), new ByteArrayInputStream(ExtractTestPdfs.nonEmbeddedTrueType(line)));

    assertThat(texts(result))
        .containsExactly(line, ExtractTestPdfs.HEADINGS.get(0), ExtractTestPdfs.HEADINGS.get(1));
    assertThat(workDir().resolve(".pdfbox.cache")).isRegularFile();
    assertThat(home).isEmptyDirectory();
  }

  // ---- the exit table ----

  @Test
  void exit0WithCellsIsTheCells() {
    assertThat(texts(run(SCRIPTED, LIMIT, "cell first", "cell second")))
        .containsExactly("first", "second");
  }

  @ParameterizedTest
  @CsvSource({
    "needs_ocr, NEEDS_OCR",
    "encrypted_pdf, ENCRYPTED_PDF",
    "too_many_pages, TOO_MANY_PAGES",
    "not_an_sbc, NOT_AN_SBC"
  })
  void exit0WithATokenIsThatRefusal(String token, JobErrorCode code) {
    assertThat(run(SCRIPTED, LIMIT, "out " + token)).isEqualTo(new ExtractionResult.Refused(code));
  }

  @Test
  void exit3IsADecompressionLimitRefusal() {
    assertThat(run(SCRIPTED, LIMIT, "cell ignored", "exit 3"))
        .isEqualTo(new ExtractionResult.Refused(JobErrorCode.DECOMPRESSION_LIMIT));
  }

  @Test
  void exit4IsAParseTimeoutRefusal() {
    assertThat(run(SCRIPTED, LIMIT, "exit 4"))
        .isEqualTo(new ExtractionResult.Refused(JobErrorCode.PARSE_TIMEOUT));
  }

  @ParameterizedTest
  @CsvSource({"5", "1", "2", "7", "137"})
  void anyOtherExitFailsEvenWithValidOutput(int exitCode) {
    assertThatThrownBy(() -> run(SCRIPTED, LIMIT, "cell valid", "exit " + exitCode))
        .isExactlyInstanceOf(ExtractionFailedException.class)
        .hasNoCause();
  }

  @Test
  void exit0WithOutputThatBreaksTheGrammarFails() {
    assertThatThrownBy(() -> run(SCRIPTED, LIMIT, "out not json"))
        .isExactlyInstanceOf(ExtractionFailedException.class);
  }

  @Test
  void aChildKilledFromOutsideFails() {
    IsolatedTextExtractor extractor =
        extractor(SCRIPTED, LIMIT, DataSize.ofMegabytes(4), handle -> handle.destroyForcibly());

    assertThatThrownBy(() -> extract(extractor, "cell valid", "sleep"))
        .isExactlyInstanceOf(ExtractionFailedException.class);
  }

  @Test
  void aChildStillRunningAtTheTimeLimitIsKilledAndIsAParseTimeout() {
    long start = System.nanoTime();

    ExtractionResult result = run(SCRIPTED, Duration.ofSeconds(1), "cell partial", "sleep");

    assertThat(result).isEqualTo(new ExtractionResult.Refused(JobErrorCode.PARSE_TIMEOUT));
    assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(10));
    assertThat(started).singleElement().satisfies(p -> assertThat(p.isAlive()).isFalse());
    assertThat(workDir()).isEmptyDirectory();
  }

  @Test
  void outputOverTheCapKillsTheChildAndFailsLongBeforeTheTimeLimit() {
    IsolatedTextExtractor extractor =
        extractor(SCRIPTED, LIMIT, DataSize.ofMegabytes(1), handle -> {});
    long start = System.nanoTime();

    assertThatThrownBy(() -> extract(extractor, "flood"))
        .isExactlyInstanceOf(ExtractionFailedException.class);
    assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(15));
    assertThat(started).singleElement().satisfies(p -> assertThat(p.isAlive()).isFalse());
  }

  @Test
  void aChildThatCannotStartFailsWithoutACauseAndLeavesNoFile() {
    IsolatedTextExtractor extractor =
        new IsolatedTextExtractor(
            properties(LIMIT, DataSize.ofMegabytes(4)),
            50,
            TEN_MB,
            SCRIPTED,
            dataDir.resolve("no-such-java-home"),
            started::add,
            step -> cleanup.add(step.name()));

    assertThatThrownBy(() -> extract(extractor, "cell x"))
        .isExactlyInstanceOf(ExtractionFailedException.class)
        .hasNoCause();
    assertThat(workDir()).isEmptyDirectory();
  }

  @Test
  void anInterruptWhileWaitingRestoresTheFlagKillsTheChildAndFails() throws Exception {
    AtomicReference<Thread> caller = new AtomicReference<>();
    IsolatedTextExtractor extractor =
        extractor(SCRIPTED, LIMIT, DataSize.ofMegabytes(4), handle -> caller.get().interrupt());
    AtomicReference<Throwable> thrown = new AtomicReference<>();
    AtomicBoolean flagAfter = new AtomicBoolean();
    Thread thread =
        new Thread(() -> {
          try {
            extract(extractor, "cell x", "sleep");
          } catch (RuntimeException e) {
            thrown.set(e);
          }
          flagAfter.set(Thread.currentThread().isInterrupted());
        });
    caller.set(thread);

    thread.start();
    thread.join(Duration.ofSeconds(20));

    assertThat(thrown.get()).isExactlyInstanceOf(ExtractionFailedException.class);
    assertThat(flagAfter).isTrue();
    assertThat(started).singleElement().satisfies(p -> assertThat(p.isAlive()).isFalse());
    assertThat(workDir()).isEmptyDirectory();
  }

  // ---- the temporary copy ----

  @Test
  void temporaryCopyIsOwnerOnlyInTheWorkFolderWhileTheChildRunsAndDeletedAfter() {
    List<String> seen = new ArrayList<>();
    IsolatedTextExtractor extractor =
        extractor(SCRIPTED, LIMIT, DataSize.ofMegabytes(4), handle -> seen.addAll(listing()));

    extract(extractor, "cell x");

    assertThat(seen)
        .singleElement()
        .asString()
        .matches(
            "extract-[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}\\.part rw-------");
    assertThat(workDir()).isEmptyDirectory();
  }

  @Test
  void exactlyTenMegabytesAreCopied() {
    String script = "cell copied\n# ";
    byte[] pdf = new byte[(int) TEN_MB];
    Arrays.fill(pdf, (byte) 'a');
    System.arraycopy(script.getBytes(StandardCharsets.US_ASCII), 0, pdf, 0, script.length());

    ExtractionResult result =
        extractor(SCRIPTED, LIMIT).extract(UUID.randomUUID(), new ByteArrayInputStream(pdf));

    assertThat(texts(result)).containsExactly("copied");
  }

  @Test
  void moreThanTenMegabytesFailWithoutStartingAChildAndLeaveNoFile() {
    InputStream pdf = new ByteArrayInputStream(new byte[(int) TEN_MB + 1]);

    assertThatThrownBy(() -> extractor(SCRIPTED, LIMIT).extract(UUID.randomUUID(), pdf))
        .isExactlyInstanceOf(ExtractionFailedException.class);
    assertThat(started).isEmpty();
    assertThat(workDir()).isEmptyDirectory();
  }

  @Test
  void aStreamThatFailsWhileCopyingFailsWithoutACauseAndLeavesNoFile() {
    InputStream failing =
        new InputStream() {
          @Override
          public int read() throws IOException {
            throw new IOException("synthetic read failure");
          }
        };

    assertThatThrownBy(() -> extractor(SCRIPTED, LIMIT).extract(UUID.randomUUID(), failing))
        .isExactlyInstanceOf(ExtractionFailedException.class)
        .hasNoCause();
    assertThat(workDir()).isEmptyDirectory();
  }

  // ---- the work folder ----

  @Test
  void theWorkFolderIsCreatedOwnerOnly() throws IOException {
    extractor(SCRIPTED, LIMIT);

    assertThat(PosixFilePermissions.toString(Files.getPosixFilePermissions(workDir())))
        .isEqualTo("rwx------");
  }

  @Test
  void anExistingWorkFolderOpenToOthersIsMadeOwnerOnly() throws IOException {
    Files.createDirectory(
        workDir(),
        PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwxr-xr-x")));
    Files.setPosixFilePermissions(workDir(), PosixFilePermissions.fromString("rwxr-xr-x"));

    extractor(SCRIPTED, LIMIT);

    assertThat(PosixFilePermissions.toString(Files.getPosixFilePermissions(workDir())))
        .isEqualTo("rwx------");
  }

  @Test
  void anExistingWorkFolderHoldingOnlyWorkFilesAndTheFontCacheIsAccepted() throws IOException {
    Files.createDirectory(workDir());
    Files.writeString(workDir().resolve("extract-" + UUID.randomUUID() + ".part"), "x");
    Files.writeString(workDir().resolve(".pdfbox.cache"), "x");

    extractor(SCRIPTED, LIMIT);

    assertThat(PosixFilePermissions.toString(Files.getPosixFilePermissions(workDir())))
        .isEqualTo("rwx------");
  }

  static Stream<Arguments> unusableWorkFolders() {
    return Stream.of(
        Arguments.of("a link to a folder"),
        Arguments.of("a regular file"),
        Arguments.of("a missing parent"),
        Arguments.of("a read-only parent"),
        Arguments.of("a folder holding another file"),
        Arguments.of("a folder holding a file named like a work file but not generated"),
        Arguments.of("a folder holding a subfolder"));
  }

  @ParameterizedTest
  @MethodSource("unusableWorkFolders")
  void aWorkFolderThatCannotHoldOwnerOnlyFilesStopsStartupWithAFixedMessage(String kind)
      throws IOException {
    Path work = unusable(kind);
    ExtractProperties properties =
        new ExtractProperties(work, DataSize.ofMegabytes(256), DataSize.ofMegabytes(4), LIMIT);

    assertThatThrownBy(() ->
            new IsolatedTextExtractor(
                properties,
                50,
                TEN_MB,
                SCRIPTED,
                Path.of(System.getProperty("java.home")),
                handle -> {},
                step -> {}))
        .isExactlyInstanceOf(IllegalStateException.class)
        .hasMessage(IsolatedTextExtractor.WORK_DIR_UNUSABLE)
        .hasNoCause();
  }

  private Path unusable(String kind) throws IOException {
    return switch (kind) {
      case "a link to a folder" ->
          Files.createSymbolicLink(
              dataDir.resolve("extract"), Files.createDirectory(dataDir.resolve("real")));
      case "a regular file" -> Files.createFile(dataDir.resolve("extract"));
      case "a missing parent" -> dataDir.resolve("absent").resolve("extract");
      case "a folder holding another file" -> {
        Path work = Files.createDirectory(dataDir.resolve("extract"));
        Files.writeString(work.resolve("notes.txt"), "shared");
        yield work;
      }
      case "a folder holding a file named like a work file but not generated" -> {
        Path work = Files.createDirectory(dataDir.resolve("extract"));
        Files.writeString(work.resolve("extract-notauuid.part"), "x");
        yield work;
      }
      case "a folder holding a subfolder" -> {
        Path work = Files.createDirectory(dataDir.resolve("extract"));
        Files.createDirectory(work.resolve("extract-" + UUID.randomUUID() + ".part"));
        yield work;
      }
      default -> {
        Path parent = Files.createDirectory(dataDir.resolve("read-only"));
        Files.setPosixFilePermissions(parent, PosixFilePermissions.fromString("r-x------"));
        yield parent.resolve("extract");
      }
    };
  }

  // ---- the reader, the decision and cleanup ----

  @Test
  void readerStopsOneByteOverTheCapAndStopsTheChild() {
    AtomicBoolean stopped = new AtomicBoolean();
    OutputReader reader =
        new OutputReader(new ByteArrayInputStream(new byte[1_025]), 1_024, () -> stopped.set(true));

    reader.run();

    assertThat(reader.state()).isEqualTo(OutputReader.State.CAP_EXCEEDED);
    assertThat(stopped).isTrue();
  }

  @Test
  void readerAcceptsOutputOfExactlyTheCap() {
    AtomicBoolean stopped = new AtomicBoolean();
    OutputReader reader =
        new OutputReader(new ByteArrayInputStream(new byte[1_024]), 1_024, () -> stopped.set(true));

    reader.run();

    assertThat(reader.state()).isEqualTo(OutputReader.State.DONE);
    assertThat(reader.output()).hasSize(1_024);
    assertThat(stopped).isFalse();
  }

  @Test
  void aReaderFailureRecordsOnlyTheFailureFlagAndStopsTheChild() {
    AtomicBoolean stopped = new AtomicBoolean();
    InputStream failing =
        new InputStream() {
          @Override
          public int read() {
            throw new IllegalStateException("synthetic failure");
          }
        };
    OutputReader reader = new OutputReader(failing, 1_024, () -> stopped.set(true));

    reader.run();

    assertThat(reader.state()).isEqualTo(OutputReader.State.FAILED);
    assertThat(stopped).isTrue();
  }

  static Stream<Arguments> decisions() {
    byte[] valid = ScriptedChildMain.cell(1, 0, "x").getBytes(StandardCharsets.UTF_8);
    byte[] broken = "not json\n".getBytes(StandardCharsets.UTF_8);
    ExtractionResult timeout = new ExtractionResult.Refused(JobErrorCode.PARSE_TIMEOUT);
    ExtractionResult memory = new ExtractionResult.Refused(JobErrorCode.DECOMPRESSION_LIMIT);
    ExtractionResult cells =
        new ExtractionResult.Cells(
            List.of(new ExtractedCell(1, CellSection.OTHER, 0, 0, "x", new Bbox(1, 2, 3, 4))));
    OutputReader.State done = OutputReader.State.DONE;
    OutputReader.State cap = OutputReader.State.CAP_EXCEEDED;
    OutputReader.State failed = OutputReader.State.FAILED;
    return Stream.of(
        Arguments.of("timeout beats exit 3", false, 3, cap, broken, timeout),
        Arguments.of("timeout beats a cap", false, 0, cap, valid, timeout),
        Arguments.of("exit 3 beats a cap", true, 3, cap, broken, memory),
        Arguments.of("exit 4 beats a reader failure", true, 4, failed, broken, timeout),
        Arguments.of("valid output", true, 0, done, valid, cells));
  }

  static Stream<Arguments> failingDecisions() {
    byte[] valid = ScriptedChildMain.cell(1, 0, "x").getBytes(StandardCharsets.UTF_8);
    byte[] broken = "not json\n".getBytes(StandardCharsets.UTF_8);
    OutputReader.State done = OutputReader.State.DONE;
    return Stream.of(
        Arguments.of("cap beats valid output", true, 0, OutputReader.State.CAP_EXCEEDED, valid),
        Arguments.of(
            "reader failure beats valid output", true, 0, OutputReader.State.FAILED, valid),
        Arguments.of("unread output fails", true, 0, OutputReader.State.RUNNING, valid),
        Arguments.of("exit 5 with valid output fails", true, 5, done, valid),
        Arguments.of("an unknown exit fails", true, 137, done, valid),
        Arguments.of("contract failure", true, 0, done, broken));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("decisions")
  void resultsFollowThePrecedenceOfTheExitTable(
      String name,
      boolean exited,
      int exitCode,
      OutputReader.State state,
      byte[] output,
      ExtractionResult expected) {
    assertThat(IsolatedTextExtractor.decide(exited, exitCode, state, output, 50))
        .isEqualTo(expected);
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("failingDecisions")
  void failuresFollowThePrecedenceOfTheExitTable(
      String name, boolean exited, int exitCode, OutputReader.State state, byte[] output) {
    assertThatThrownBy(() -> IsolatedTextExtractor.decide(exited, exitCode, state, output, 50))
        .isExactlyInstanceOf(ExtractionFailedException.class);
  }

  /** Each step records whether the child, the reader and the file still exist at that moment. */
  @Test
  void cleanupKillsAndWaitsThenJoinsTheReaderThenDeletesTheFile() {
    AtomicReference<Path> file = new AtomicReference<>();
    List<String> steps = new CopyOnWriteArrayList<>();
    IsolatedTextExtractor extractor =
        new IsolatedTextExtractor(
            properties(Duration.ofSeconds(1), DataSize.ofMegabytes(4)),
            50,
            TEN_MB,
            SCRIPTED,
            Path.of(System.getProperty("java.home")),
            handle -> {
              started.add(handle);
              file.set(workDir().resolve(listing().getFirst().split(" ")[0]));
            },
            step ->
                steps.add(
                    step
                        + " child="
                        + started.getFirst().isAlive()
                        + " reader="
                        + readerAlive()
                        + " file="
                        + Files.exists(file.get())));

    extract(extractor, "cell x", "sleep");

    assertThat(steps).hasSize(4);
    assertThat(steps.get(0)).startsWith("CHILD_STOPPED child=false").endsWith(" file=true");
    assertThat(steps.get(1)).isEqualTo("READER_JOINED child=false reader=false file=true");
    assertThat(steps.get(2)).isEqualTo("DELETING_TEMP child=false reader=false file=true");
    assertThat(steps.get(3)).isEqualTo("TEMP_DELETED child=false reader=false file=false");
  }

  // ---- a parent that dies ----

  /**
   * The helper parent starts the real child on a named pipe with no writer, so the child blocks
   * opening it. The parent is killed well before its 1-second limit, so only the child's own
   * deadline (the limit plus 2 seconds) can end it.
   */
  @Test
  void childOutlivingAKilledParentHaltsItselfShortlyAfterItsTimeLimit() throws Exception {
    Path work = Files.createDirectory(dataDir.resolve("helper-extract"));
    Files.setPosixFilePermissions(work, PosixFilePermissions.fromString("rwx------"));
    Process helper =
        new ProcessBuilder(
                Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-cp",
                System.getProperty("java.class.path"),
                ExtractorHelperMain.class.getName(),
                work.toString(),
                "1000")
            .redirectError(ProcessBuilder.Redirect.DISCARD)
            .start();
    ProcessHandle child = null;
    try (BufferedReader out =
        new BufferedReader(
            new InputStreamReader(helper.getInputStream(), StandardCharsets.UTF_8))) {
      child = ProcessHandle.of(Long.parseLong(out.readLine().substring("child ".length()))).get();
      long start = System.nanoTime();

      helper.destroyForcibly().waitFor();

      assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(1));
      assertThat(child.isAlive()).isTrue();
      ProcessHandle watched = child;
      await().atMost(Duration.ofSeconds(6)).until(() -> !watched.isAlive());
      assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(6));
    } finally {
      if (child != null) {
        child.destroyForcibly();
      }
    }
  }

  // ---- helpers ----

  private Path workDir() {
    return dataDir.resolve("extract");
  }

  private ExtractProperties properties(Duration timeout, DataSize maxOutput) {
    return new ExtractProperties(workDir(), DataSize.ofMegabytes(256), maxOutput, timeout);
  }

  private IsolatedTextExtractor extractor(String mainClass, Duration timeout) {
    return extractor(mainClass, timeout, DataSize.ofMegabytes(4), handle -> {});
  }

  private IsolatedTextExtractor extractor(
      String mainClass, Duration timeout, DataSize maxOutput, Consumer<ProcessHandle> onStart) {
    return new IsolatedTextExtractor(
        properties(timeout, maxOutput),
        50,
        TEN_MB,
        mainClass,
        Path.of(System.getProperty("java.home")),
        handle -> {
          started.add(handle);
          onStart.accept(handle);
        },
        step -> cleanup.add(step.name()));
  }

  private ExtractionResult run(String mainClass, Duration timeout, String... script) {
    return extract(extractor(mainClass, timeout), script);
  }

  private static ExtractionResult extract(IsolatedTextExtractor extractor, String... script) {
    byte[] bytes = (String.join("\n", script) + "\n").getBytes(StandardCharsets.UTF_8);
    return extractor.extract(UUID.randomUUID(), new ByteArrayInputStream(bytes));
  }

  private Path temp() throws IOException {
    return Files.write(workDir().resolve("extract-" + UUID.randomUUID() + ".part"), new byte[1]);
  }

  private List<String> listing() {
    try (Stream<Path> files = Files.list(workDir())) {
      return files
          .map(f -> {
            try {
              return f.getFileName()
                  + " "
                  + PosixFilePermissions.toString(
                      Files.getPosixFilePermissions(f, LinkOption.NOFOLLOW_LINKS));
            } catch (IOException e) {
              throw new IllegalStateException(e);
            }
          })
          .toList();
    } catch (IOException e) {
      throw new IllegalStateException(e);
    }
  }

  private static boolean readerAlive() {
    return Thread.getAllStackTraces().keySet().stream()
        .anyMatch(t -> t.getName().equals(IsolatedTextExtractor.READER_THREAD) && t.isAlive());
  }

  private static List<String> texts(ExtractionResult result) {
    return ((ExtractionResult.Cells) result).cells().stream().map(ExtractedCell::text).toList();
  }
}
