package app.cairn.documents.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.awaitility.Awaitility.await;

import app.cairn.documents.DocumentStorageException;
import app.cairn.documents.RejectionReason;
import app.cairn.documents.SyntheticPdfs;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.util.unit.DataSize;

class PdfInspectorTest {

  private static final Duration LIMIT = Duration.ofSeconds(30);

  @TempDir Path dir;

  private final CountDownLatch release = new CountDownLatch(1);
  private PdfInspector inspector;

  @AfterEach
  void closeInspector() {
    release.countDown();
    if (inspector != null) {
      inspector.close();
    }
  }

  @ParameterizedTest
  @ValueSource(ints = {1, 2, 50})
  void pdfWithinThePageLimitIsAcceptedWithItsPageCount(int pages) throws IOException {
    inspector = pdfBox(LIMIT);

    PdfInspection result = inspector.inspect(write(SyntheticPdfs.withPages(pages)));

    assertThat(result).isEqualTo(new PdfInspection.Accepted(pages));
  }

  @Test
  void pdfWithOneMorePageThanTheLimitIsRefused() throws IOException {
    inspector = pdfBox(LIMIT);

    PdfInspection result = inspector.inspect(write(SyntheticPdfs.withPages(51)));

    assertThat(result).isEqualTo(new PdfInspection.Refused(RejectionReason.TOO_MANY_PAGES));
  }

  @Test
  void pdfThatNeedsAUserPasswordIsRefusedAsEncrypted() throws IOException {
    inspector = pdfBox(LIMIT);

    PdfInspection result = inspector.inspect(write(SyntheticPdfs.encryptedWithUserPassword()));

    assertThat(result).isEqualTo(new PdfInspection.Refused(RejectionReason.ENCRYPTED_PDF));
  }

  @Test
  void pdfEncryptedWithOnlyAnOwnerPasswordIsRefusedAsEncrypted() throws IOException {
    inspector = pdfBox(LIMIT);

    PdfInspection result = inspector.inspect(write(SyntheticPdfs.encryptedWithOwnerPasswordOnly()));

    assertThat(result).isEqualTo(new PdfInspection.Refused(RejectionReason.ENCRYPTED_PDF));
  }

  @Test
  void magicBytesFollowedByGarbageAreRefusedAsNotAPdf() throws IOException {
    inspector = pdfBox(LIMIT);

    PdfInspection result = inspector.inspect(write(SyntheticPdfs.magicBytesThenGarbage()));

    assertThat(result).isEqualTo(new PdfInspection.Refused(RejectionReason.NOT_A_PDF));
  }

  @Test
  void pdfWithoutPagesIsRefusedAsNotAPdf() throws IOException {
    inspector = pdfBox(LIMIT);

    PdfInspection result = inspector.inspect(write(SyntheticPdfs.withoutPages()));

    assertThat(result).isEqualTo(new PdfInspection.Refused(RejectionReason.NOT_A_PDF));
  }

  @Test
  void counterThatRunsPastTheLimitIsRefusedAsParseTimeout() throws IOException {
    inspector =
        new PdfInspector(
            50,
            Duration.ofMillis(100),
            2,
            Duration.ZERO,
            4,
            (file, maxPages) -> {
              release.await(1, TimeUnit.MINUTES);
              return new PdfInspection.Accepted(1);
            });

    PdfInspection result = inspector.inspect(write(SyntheticPdfs.withPages(1)));

    assertThat(result).isEqualTo(new PdfInspection.Refused(RejectionReason.PARSE_TIMEOUT));
  }

  @Test
  void counterIsInterruptedWhenItRunsPastTheLimit() throws Exception {
    CountDownLatch interrupted = new CountDownLatch(1);
    inspector =
        new PdfInspector(
            50,
            Duration.ofMillis(100),
            2,
            Duration.ZERO,
            4,
            (file, maxPages) -> {
              try {
                release.await(1, TimeUnit.MINUTES);
              } catch (InterruptedException e) {
                interrupted.countDown();
              }
              return new PdfInspection.Accepted(1);
            });

    inspector.inspect(write(SyntheticPdfs.withPages(1)));

    assertThat(interrupted.await(10, TimeUnit.SECONDS)).isTrue();
  }

  @Test
  void counterIOExceptionIsRefusedAsNotAPdf() throws IOException {
    inspector =
        new PdfInspector(
            50,
            LIMIT,
            2,
            Duration.ZERO,
            4,
            (file, maxPages) -> {
              throw new IOException("synthetic parse failure");
            });

    PdfInspection result = inspector.inspect(write(SyntheticPdfs.withPages(1)));

    assertThat(result).isEqualTo(new PdfInspection.Refused(RejectionReason.NOT_A_PDF));
  }

  @Test
  void parserScratchFilesAreRemovedAfterInspection() throws IOException {
    inspector = pdfBox(LIMIT);
    Path file = write(SyntheticPdfs.withPages(3));

    inspector.inspect(file);

    try (var listing = Files.list(dir)) {
      assertThat(listing).containsExactly(file);
    }
  }

  private PdfInspector pdfBox(Duration timeout) {
    return new PdfInspector(properties(timeout, DataSize.ofMegabytes(64)));
  }

  private DocumentsProperties properties(Duration timeout, DataSize maxDecoded) {
    return new DocumentsProperties(
        dir,
        DataSize.ofMegabytes(10),
        50,
        timeout,
        2,
        Duration.ZERO,
        4,
        maxDecoded,
        DataSize.ofMegabytes(256));
  }

  // The counter runs on the parse thread, which may start late; wait for its count, then check it
  // stays there.
  private static void awaitCalls(InterruptIgnoringCounter counter, int calls) {
    await().atMost(Duration.ofSeconds(10)).until(() -> counter.calls.get() == calls);
    assertThat(counter.calls.get()).isEqualTo(calls);
  }

  private Path write(byte[] bytes) throws IOException {
    return Files.write(dir.resolve("upload-" + java.util.UUID.randomUUID() + ".part"), bytes);
  }

  @Test
  void callAtTheLiveParseCapIsRefusedAsBusyWithoutCallingTheCounter() throws IOException {
    InterruptIgnoringCounter counter = new InterruptIgnoringCounter(release);
    inspector = new PdfInspector(50, Duration.ofMillis(100), 2, Duration.ZERO, 4, counter);
    Path file = write(SyntheticPdfs.withPages(1));

    PdfInspection first = inspector.inspect(file);
    PdfInspection second = inspector.inspect(file);
    PdfInspection third = inspector.inspect(file);

    assertThat(first).isEqualTo(new PdfInspection.Refused(RejectionReason.PARSE_TIMEOUT));
    assertThat(second).isEqualTo(new PdfInspection.Refused(RejectionReason.PARSE_TIMEOUT));
    assertThat(third).isEqualTo(new PdfInspection.Refused(RejectionReason.PARSER_BUSY));
    awaitCalls(counter, 2);
  }

  @Test
  void liveParsesNeverExceedTheCap() throws IOException {
    InterruptIgnoringCounter counter = new InterruptIgnoringCounter(release);
    inspector = new PdfInspector(50, Duration.ofMillis(50), 2, Duration.ZERO, 4, counter);
    Path file = write(SyntheticPdfs.withPages(1));

    inspector.inspect(file);
    inspector.inspect(file);
    inspector.inspect(file);
    inspector.inspect(file);

    await().atMost(Duration.ofSeconds(10)).until(() -> counter.mostAtOnce.get() == 2);
    assertThat(counter.mostAtOnce.get()).isEqualTo(2);
    assertThat(inspector.liveParses()).isEqualTo(2);
  }

  @Test
  void parsesAreAcceptedAgainOnceTheStuckOnesReturn() throws IOException {
    InterruptIgnoringCounter counter = new InterruptIgnoringCounter(release);
    inspector = new PdfInspector(50, Duration.ofSeconds(1), 2, Duration.ZERO, 4, counter);
    Path file = write(SyntheticPdfs.withPages(1));
    inspector.inspect(file);
    inspector.inspect(file);
    release.countDown();
    await().atMost(Duration.ofSeconds(10)).until(() -> inspector.liveParses() == 0);

    PdfInspection result = inspector.inspect(file);

    assertThat(result).isEqualTo(new PdfInspection.Accepted(1));
  }

  @Test
  void uploadsPastTheWaiterCapAreRefusedAtOnceWithoutCallingTheCounter() throws Exception {
    InterruptIgnoringCounter counter = new InterruptIgnoringCounter(release);
    inspector = new PdfInspector(50, Duration.ofSeconds(1), 2, Duration.ofMinutes(5), 1, counter);
    Path file = write(SyntheticPdfs.withPages(1));
    inspector.inspect(file);
    inspector.inspect(file);
    CompletableFuture<PdfInspection> waiter =
        CompletableFuture.supplyAsync(() -> inspector.inspect(file));
    await().atMost(Duration.ofSeconds(10)).until(() -> inspector.waitingForSlot() == 1);
    long start = System.nanoTime();

    PdfInspection fourth = inspector.inspect(file);

    assertThat(fourth).isEqualTo(new PdfInspection.Refused(RejectionReason.PARSER_BUSY));
    assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(1));
    assertThat(inspector.waitingForSlot()).isEqualTo(1);
    awaitCalls(counter, 2);
    release.countDown();
    assertThat(waiter.get(30, TimeUnit.SECONDS)).isEqualTo(new PdfInspection.Accepted(1));
  }

  @Test
  void zeroWaiterCapRefusesAtOnceEvenWithAWait() throws IOException {
    InterruptIgnoringCounter counter = new InterruptIgnoringCounter(release);
    inspector = new PdfInspector(50, Duration.ofMillis(100), 2, Duration.ofMinutes(5), 0, counter);
    Path file = write(SyntheticPdfs.withPages(1));
    inspector.inspect(file);
    inspector.inspect(file);

    PdfInspection third = inspector.inspect(file);

    assertThat(third).isEqualTo(new PdfInspection.Refused(RejectionReason.PARSER_BUSY));
  }

  @Test
  void outOfMemoryInTheParserIsAStorageErrorNotARefusal() throws IOException {
    inspector =
        new PdfInspector(
            50,
            LIMIT,
            2,
            Duration.ZERO,
            4,
            (file, maxPages) -> {
              throw new OutOfMemoryError("synthetic heap exhaustion");
            });
    Path file = write(SyntheticPdfs.withPages(1));

    Throwable thrown = catchThrowable(() -> inspector.inspect(file));

    assertThat(thrown)
        .isInstanceOf(DocumentStorageException.class)
        .hasMessageContaining("OutOfMemoryError")
        .hasMessageNotContaining("synthetic heap exhaustion")
        .hasNoCause();
    // The parse thread releases its slot in a finally block, just after the caller has the error.
    await().atMost(Duration.ofSeconds(5)).until(() -> inspector.liveParses() == 0);
  }

  @Test
  void pdfWhoseStreamsDecodePastTheBudgetIsRefusedBeforePdfBoxOpensIt() throws IOException {
    inspector = new PdfInspector(properties(LIMIT, DataSize.ofMegabytes(1)));

    PdfInspection result =
        inspector.inspect(write(SyntheticPdfs.objectStreamFlateBomb(2 * 1024 * 1024)));

    assertThat(result).isEqualTo(new PdfInspection.Refused(RejectionReason.DECOMPRESSION_LIMIT));
  }

  @Test
  void callThatGetsASlotWithinTheWaitIsParsed() throws Exception {
    InterruptIgnoringCounter counter = new InterruptIgnoringCounter(release);
    inspector = new PdfInspector(50, Duration.ofSeconds(1), 2, Duration.ofSeconds(30), 4, counter);
    Path file = write(SyntheticPdfs.withPages(1));
    inspector.inspect(file);
    inspector.inspect(file);
    CompletableFuture<PdfInspection> third =
        CompletableFuture.supplyAsync(() -> inspector.inspect(file));
    await().atMost(Duration.ofSeconds(10)).until(() -> inspector.waitingForSlot() == 1);

    release.countDown();

    assertThat(third.get(30, TimeUnit.SECONDS)).isEqualTo(new PdfInspection.Accepted(1));
    awaitCalls(counter, 3);
  }

  @Test
  void callWhoseWaitExpiresIsRefusedAsBusyWithoutCallingTheCounter() throws IOException {
    InterruptIgnoringCounter counter = new InterruptIgnoringCounter(release);
    inspector = new PdfInspector(50, Duration.ofMillis(100), 2, Duration.ofMillis(200), 4, counter);
    Path file = write(SyntheticPdfs.withPages(1));
    inspector.inspect(file);
    inspector.inspect(file);
    long start = System.nanoTime();

    PdfInspection third = inspector.inspect(file);

    assertThat(third).isEqualTo(new PdfInspection.Refused(RejectionReason.PARSER_BUSY));
    assertThat(Duration.ofNanos(System.nanoTime() - start))
        .isGreaterThanOrEqualTo(Duration.ofMillis(200));
    awaitCalls(counter, 2);
  }

  @Test
  void interruptedWaiterReturnsPromptlyAndLeavesTheCountUnchanged() throws Exception {
    InterruptIgnoringCounter counter = new InterruptIgnoringCounter(release);
    inspector = new PdfInspector(50, Duration.ofMillis(100), 2, Duration.ofMinutes(5), 4, counter);
    Path file = write(SyntheticPdfs.withPages(1));
    inspector.inspect(file);
    inspector.inspect(file);
    AtomicReference<PdfInspection> result = new AtomicReference<>();
    Thread waiter = new Thread(() -> result.set(inspector.inspect(file)));
    waiter.start();
    await().atMost(Duration.ofSeconds(10)).until(() -> inspector.waitingForSlot() == 1);

    waiter.interrupt();
    waiter.join(Duration.ofSeconds(5));

    assertThat(waiter.isAlive()).isFalse();
    assertThat(result.get()).isEqualTo(new PdfInspection.Refused(RejectionReason.PARSER_BUSY));
    assertThat(inspector.liveParses()).isEqualTo(2);
    assertThat(inspector.waitingForSlot()).isZero();
    awaitCalls(counter, 2);
  }

  /** Behaves like PDFBox on a bomb: keeps going when interrupted, until the test releases it. */
  private static final class InterruptIgnoringCounter implements PdfInspector.PageCounter {
    private final CountDownLatch release;
    private final AtomicInteger calls = new AtomicInteger();
    private final AtomicInteger running = new AtomicInteger();
    private final AtomicInteger mostAtOnce = new AtomicInteger();

    InterruptIgnoringCounter(CountDownLatch release) {
      this.release = release;
    }

    @Override
    public PdfInspection count(Path file, int maxPages) {
      calls.incrementAndGet();
      mostAtOnce.accumulateAndGet(running.incrementAndGet(), Math::max);
      try {
        awaitIgnoringInterrupts();
      } finally {
        running.decrementAndGet();
      }
      return new PdfInspection.Accepted(1);
    }

    private void awaitIgnoringInterrupts() {
      boolean released = false;
      while (!released) {
        try {
          released = release.await(1, TimeUnit.MINUTES);
        } catch (InterruptedException e) {
          // Ignored on purpose, as a parser busy inflating a stream would.
        }
      }
    }
  }
}
