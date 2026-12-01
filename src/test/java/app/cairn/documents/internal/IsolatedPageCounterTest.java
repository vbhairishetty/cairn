package app.cairn.documents.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import app.cairn.documents.RejectionReason;
import app.cairn.documents.SyntheticPdfs;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

class IsolatedPageCounterTest {

  private static final long HEAP = 256L * 1024 * 1024;
  private static final long NO_DECODE_BUDGET = Long.MAX_VALUE;

  @TempDir Path dir;

  private PdfInspector inspector;

  @AfterEach
  void closeInspector() {
    if (inspector != null) {
      inspector.close();
    }
  }

  @Test
  void commandHoldsOnlyFixedArgumentsAndTheGeneratedFilePath() throws IOException {
    Path file = temp(SyntheticPdfs.withPages(1));

    List<String> command = counter(NO_DECODE_BUDGET).command(file, 50);

    assertThat(command)
        .containsExactly(
            Path.of(System.getProperty("java.home"), "bin", "java").toString(),
            "-Xmx" + HEAP,
            "-XX:+ExitOnOutOfMemoryError",
            "-XX:+DisplayVMOutputToStderr",
            "-XX:+UseSerialGC",
            "-XX:TieredStopAtLevel=1",
            "-Djava.awt.headless=true",
            "-cp",
            System.getProperty("java.class.path"),
            PdfInspectorMain.class.getName(),
            file.toAbsolutePath().normalize().toString(),
            "50");
  }

  @Test
  void fileThatIsNotAGeneratedTemporaryUploadIsNeverPassedToTheChild() throws IOException {
    Path named = Files.write(dir.resolve("Synthetic Person; rm -rf.pdf"), new byte[] {1});

    assertThatThrownBy(() -> counter(NO_DECODE_BUDGET).command(named, 50))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageNotContaining("Synthetic");
  }

  @Test
  void temporaryUploadOutsideTheDataDirectoryIsNeverPassedToTheChild() throws IOException {
    Path elsewhere = Files.createDirectory(dir.resolve("elsewhere"));
    Path file =
        Files.write(elsewhere.resolve("upload-" + UUID.randomUUID() + ".part"), new byte[1]);

    assertThatThrownBy(() -> counter(NO_DECODE_BUDGET).command(file, 50))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void childCountsThePagesOfANormalPdf() throws Exception {
    PdfInspection result = counter(NO_DECODE_BUDGET).count(temp(SyntheticPdfs.withPages(3)), 50);

    assertThat(result).isEqualTo(new PdfInspection.Accepted(3));
  }

  /**
   * The child alone, without the decode budget. Where PDFBox inflates the stream, the child's heap
   * limit stops it; with a tab after the keyword PDFBox never inflates it and counts the one page.
   * Either way the work stays in the child.
   */
  static Stream<Arguments> bombSpellings() {
    PdfInspection outOfMemory = new PdfInspection.Refused(RejectionReason.DECOMPRESSION_LIMIT);
    return Stream.of(
        Arguments.of(SyntheticPdfs.BombSpelling.STANDARD, outOfMemory),
        Arguments.of(SyntheticPdfs.BombSpelling.SPACE_BEFORE_LINE_FEED, outOfMemory),
        Arguments.of(SyntheticPdfs.BombSpelling.TWO_SPACES_BEFORE_CRLF, outOfMemory),
        Arguments.of(
            SyntheticPdfs.BombSpelling.TAB_BEFORE_LINE_FEED, new PdfInspection.Accepted(1)),
        Arguments.of(SyntheticPdfs.BombSpelling.COMMENT_AFTER_DICTIONARY, outOfMemory),
        Arguments.of(SyntheticPdfs.BombSpelling.COMMENT_LINE_BEFORE_STREAM, outOfMemory),
        Arguments.of(SyntheticPdfs.BombSpelling.DUPLICATE_FILTER, outOfMemory),
        Arguments.of(SyntheticPdfs.BombSpelling.INDIRECT_FILTER, outOfMemory));
  }

  @ParameterizedTest
  @MethodSource("bombSpellings")
  void everySpellingOfTheLargeBombStaysInTheChild(
      SyntheticPdfs.BombSpelling spelling, PdfInspection expected) throws Exception {
    long before = usedHeap();

    PdfInspection result =
        counter(NO_DECODE_BUDGET)
            .countInChild(temp(SyntheticPdfs.largeObjectStreamBomb(spelling)), 50);

    assertThat(result).isEqualTo(expected);
    assertThat(usedHeap() - before).isLessThan(512L * 1024 * 1024);
  }

  private static long usedHeap() {
    Runtime runtime = Runtime.getRuntime();
    return runtime.totalMemory() - runtime.freeMemory();
  }

  @Test
  void childStillParsingAtTheTimeLimitIsKilledAndLeavesNoProcess() throws Exception {
    AtomicReference<ProcessHandle> child = new AtomicReference<>();
    IsolatedPageCounter counter = new IsolatedPageCounter(dir, HEAP, NO_DECODE_BUDGET, child::set);
    inspector = new PdfInspector(50, Duration.ofMillis(50), 2, Duration.ZERO, 4, counter);

    PdfInspection result = inspector.inspect(temp(SyntheticPdfs.slowToOpen()));

    assertThat(result).isEqualTo(new PdfInspection.Refused(RejectionReason.PARSE_TIMEOUT));
    await().atMost(Duration.ofSeconds(30)).until(() -> inspector.liveParses() == 0);
    assertThat(child.get()).isNotNull();
    assertThat(child.get().isAlive()).isFalse();
    assertThat(ProcessHandle.current().children().filter(p -> p.pid() == child.get().pid()))
        .isEmpty();
  }

  @Test
  void decodeBudgetRefusesBeforeAnyChildStarts() throws Exception {
    AtomicReference<ProcessHandle> child = new AtomicReference<>();
    IsolatedPageCounter counter = new IsolatedPageCounter(dir, HEAP, 1024 * 1024, child::set);

    PdfInspection result =
        counter.count(temp(SyntheticPdfs.objectStreamFlateBomb(2 * 1024 * 1024)), 50);

    assertThat(result).isEqualTo(new PdfInspection.Refused(RejectionReason.DECOMPRESSION_LIMIT));
    assertThat(child.get()).isNull();
  }

  @Test
  void outOfMemoryExitIsADecompressionLimitRefusal() {
    assertThat(IsolatedPageCounter.parse(3, "", 50))
        .isEqualTo(new PdfInspection.Refused(RejectionReason.DECOMPRESSION_LIMIT));
  }

  @Test
  void childResultLinesAreParsed() {
    assertThat(IsolatedPageCounter.parse(0, "accepted 12\n", 50))
        .isEqualTo(new PdfInspection.Accepted(12));
    assertThat(IsolatedPageCounter.parse(0, "too_many_pages\n", 50))
        .isEqualTo(new PdfInspection.Refused(RejectionReason.TOO_MANY_PAGES));
    assertThat(IsolatedPageCounter.parse(0, "encrypted_pdf\n", 50))
        .isEqualTo(new PdfInspection.Refused(RejectionReason.ENCRYPTED_PDF));
    assertThat(IsolatedPageCounter.parse(0, "not_a_pdf\n", 50))
        .isEqualTo(new PdfInspection.Refused(RejectionReason.NOT_A_PDF));
  }

  @Test
  void anyOtherExitOrOutputIsAnUnexplainedFailure() {
    assertThatThrownBy(() -> IsolatedPageCounter.parse(1, "accepted 1\n", 50))
        .isInstanceOf(InspectorFailedException.class);
    assertThatThrownBy(() -> IsolatedPageCounter.parse(137, "", 50))
        .isInstanceOf(InspectorFailedException.class);
    assertThatThrownBy(() -> IsolatedPageCounter.parse(0, "", 50))
        .isInstanceOf(InspectorFailedException.class);
    assertThatThrownBy(() -> IsolatedPageCounter.parse(0, "accepted 51\n", 50))
        .isInstanceOf(InspectorFailedException.class);
    assertThatThrownBy(() -> IsolatedPageCounter.parse(0, "accepted 0\n", 50))
        .isInstanceOf(InspectorFailedException.class);
    assertThatThrownBy(() -> IsolatedPageCounter.parse(0, "accepted 3\nextra\n", 50))
        .isInstanceOf(InspectorFailedException.class);
  }

  private IsolatedPageCounter counter(long maxDecodedBytes) {
    return new IsolatedPageCounter(dir, HEAP, maxDecodedBytes, handle -> {});
  }

  private Path temp(byte[] bytes) throws IOException {
    return Files.write(dir.resolve("upload-" + UUID.randomUUID() + ".part"), bytes);
  }
}
