package app.cairn.extract.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import app.cairn.documents.DocumentKind;
import app.cairn.documents.DocumentStorageException;
import app.cairn.documents.DocumentStore;
import app.cairn.documents.StoreResult;
import app.cairn.documents.StoredDocument;
import app.cairn.documents.UploadLimits;
import app.cairn.extract.CellSection;
import app.cairn.jobs.JobErrorCode;
import app.cairn.jobs.JobOutcome;
import app.cairn.jobs.JobType;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.dao.DataIntegrityViolationException;

/**
 * Criteria 8, 9, 10 and 13: validation, the outcome table, the interrupt check and the log line.
 */
@ExtendWith(OutputCaptureExtension.class)
class ExtractionJobHandlerTest {

  private static final JobOutcome INTERNAL_ERROR = JobOutcome.failure(JobErrorCode.INTERNAL_ERROR);
  // Stands in for document text inside an exception message.
  private static final String SECRET = "ZZ-FAKE-CELL-TEXT copay text";
  private static final Bbox BOX = new Bbox(1, 2, 3, 4);

  private final UUID documentId = UUID.randomUUID();
  private final FakeDocuments documents = new FakeDocuments();
  private final RecordingWriter writer = new RecordingWriter();

  @Test
  void validCellsAreWrittenAsOneSetAndTheOutcomeIsSuccess() {
    List<ExtractedCell> cells = TestCells.cells("FAKE-A", 3);

    JobOutcome outcome = handler((id, pdf) -> new ExtractionResult.Cells(cells)).handle(documentId);

    assertThat(outcome).isEqualTo(JobOutcome.success());
    assertThat(writer.calls).containsExactly(new Write(documentId, cells));
  }

  @Test
  void typeIsExtract() {
    assertThat(handler((id, pdf) -> null).type()).isEqualTo(JobType.EXTRACT);
  }

  @Test
  void theExtractorGetsTheDocumentIdAndTheStoredBytes() {
    List<Object> seen = new ArrayList<>();

    handler(
            (id, pdf) -> {
              seen.add(id);
              seen.add(new String(readAll(pdf), StandardCharsets.US_ASCII));
              return new ExtractionResult.Cells(TestCells.cells("FAKE-A", 1));
            })
        .handle(documentId);

    assertThat(seen).containsExactly(documentId, "%PDF-fake");
  }

  @Test
  void theStreamIsClosedAfterASuccessfulExtraction() {
    handler((id, pdf) -> new ExtractionResult.Cells(TestCells.cells("FAKE-A", 1)))
        .handle(documentId);

    assertThat(documents.closed).isTrue();
  }

  @Test
  void theStreamIsClosedWhenTheExtractorThrows() {
    handler(
            (id, pdf) -> {
              throw new IllegalStateException(SECRET);
            })
        .handle(documentId);

    assertThat(documents.closed).isTrue();
  }

  @Test
  void noDocumentRowBeforeTheTransactionIsInternalErrorWithoutExtracting() {
    documents.missing = true;
    List<UUID> extracted = new ArrayList<>();

    JobOutcome outcome =
        handler(
                (id, pdf) -> {
                  extracted.add(id);
                  return new ExtractionResult.Cells(TestCells.cells("FAKE-A", 1));
                })
            .handle(documentId);

    assertThat(outcome).isEqualTo(INTERNAL_ERROR);
    assertThat(extracted).isEmpty();
    assertThat(writer.calls).isEmpty();
  }

  @Test
  void noDocumentRowInsideTheTransactionIsInternalError() {
    writer.result = () -> false;

    JobOutcome outcome =
        handler((id, pdf) -> new ExtractionResult.Cells(TestCells.cells("FAKE-A", 1)))
            .handle(documentId);

    assertThat(outcome).isEqualTo(INTERNAL_ERROR);
  }

  @Test
  void storageFailureFromOpenIsInternalError() {
    documents.openFailure = new DocumentStorageException("document file could not be read");

    JobOutcome outcome =
        handler((id, pdf) -> new ExtractionResult.Cells(TestCells.cells("FAKE-A", 1)))
            .handle(documentId);

    assertThat(outcome).isEqualTo(INTERNAL_ERROR);
    assertThat(writer.calls).isEmpty();
  }

  @ParameterizedTest
  @EnumSource(
      value = JobErrorCode.class,
      names = {
        "NEEDS_OCR",
        "NOT_AN_SBC",
        "ENCRYPTED_PDF",
        "TOO_MANY_PAGES",
        "DECOMPRESSION_LIMIT",
        "PARSE_TIMEOUT"
      })
  void refusalFailsWithItsOwnCodeAndWritesNothing(JobErrorCode code) {
    JobOutcome outcome =
        handler((id, pdf) -> new ExtractionResult.Refused(code)).handle(documentId);

    assertThat(outcome).isEqualTo(JobOutcome.failure(code));
    assertThat(writer.calls).isEmpty();
  }

  @Test
  void refusedAcceptsOnlyTheSixRefusalCodes() {
    assertThatThrownBy(() -> new ExtractionResult.Refused(JobErrorCode.INTERNAL_ERROR))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new ExtractionResult.Refused(null))
        .isInstanceOf(NullPointerException.class);
  }

  @Test
  void cellsAreCopiedSoALaterChangeToTheListIsNotSeen() {
    List<ExtractedCell> source = new ArrayList<>(TestCells.cells("FAKE-A", 2));
    ExtractionResult.Cells cells = new ExtractionResult.Cells(source);

    source.clear();

    assertThat(cells.cells()).hasSize(2);
  }

  static Stream<Arguments> failuresInsideOrAroundTheWrite() {
    return Stream.of(
        Arguments.argumentSet(
            "lock timeout", new CannotAcquireLockException("canceling statement: lock timeout")),
        Arguments.argumentSet(
            "database error", new DataIntegrityViolationException("duplicate key " + SECRET)),
        Arguments.argumentSet("listener exception", new IllegalStateException(SECRET)));
  }

  @ParameterizedTest
  @MethodSource("failuresInsideOrAroundTheWrite")
  void failureInsideTheTransactionIsInternalError(RuntimeException failure) {
    writer.result =
        () -> {
          throw failure;
        };

    JobOutcome outcome =
        handler((id, pdf) -> new ExtractionResult.Cells(TestCells.cells("FAKE-A", 1)))
            .handle(documentId);

    assertThat(outcome).isEqualTo(INTERNAL_ERROR);
  }

  @Test
  void anyOtherExceptionFromTheExtractorIsInternalError() {
    JobOutcome outcome =
        handler(
                (id, pdf) -> {
                  throw new IllegalStateException(SECRET);
                })
            .handle(documentId);

    assertThat(outcome).isEqualTo(INTERNAL_ERROR);
    assertThat(writer.calls).isEmpty();
  }

  @Test
  void aNullResultFromTheExtractorIsInternalError() {
    JobOutcome outcome = handler((id, pdf) -> null).handle(documentId);

    assertThat(outcome).isEqualTo(INTERNAL_ERROR);
  }

  @Test
  void aNullCellInTheResultIsInternalError() {
    JobOutcome outcome =
        handler((id, pdf) -> new ExtractionResult.Cells(Arrays.asList(validCell(), null)))
            .handle(documentId);

    assertThat(outcome).isEqualTo(INTERNAL_ERROR);
    assertThat(writer.calls).isEmpty();
  }

  @ParameterizedTest
  @MethodSource("app.cairn.extract.internal.CellValidatorTest#invalidSets")
  void invalidCellsAreInternalErrorAndNothingIsWritten(List<ExtractedCell> cells, CellRule rule) {
    JobOutcome outcome = handler((id, pdf) -> new ExtractionResult.Cells(cells)).handle(documentId);

    assertThat(outcome).isEqualTo(INTERNAL_ERROR);
    assertThat(writer.calls).isEmpty();
  }

  @ParameterizedTest
  @MethodSource("app.cairn.extract.internal.CellValidatorTest#validSets")
  void cellsAtTheLimitsAreWritten(List<ExtractedCell> cells) {
    JobOutcome outcome = handler((id, pdf) -> new ExtractionResult.Cells(cells)).handle(documentId);

    assertThat(outcome).isEqualTo(JobOutcome.success());
    assertThat(writer.calls).hasSize(1);
  }

  @Test
  void interruptedHandlerWritesNothingKeepsTheFlagAndFailsWithInternalError() {
    JobOutcome outcome;
    boolean flagAfter;
    try {
      outcome =
          handler(
                  (id, pdf) -> {
                    // The worker interrupts a call it stopped or timed out while the extractor
                    // runs.
                    Thread.currentThread().interrupt();
                    return new ExtractionResult.Cells(TestCells.cells("FAKE-A", 1));
                  })
              .handle(documentId);
    } finally {
      flagAfter = Thread.interrupted();
    }

    assertThat(outcome).isEqualTo(INTERNAL_ERROR);
    assertThat(flagAfter).isTrue();
    assertThat(writer.calls).isEmpty();
  }

  @Test
  void successLogsOneFinishedLineWithIdsCountOutcomeAndDuration(CapturedOutput output) {
    handler((id, pdf) -> new ExtractionResult.Cells(TestCells.cells("FAKE-A", 3)))
        .handle(documentId);

    assertThat(handlerLines(output))
        .containsExactly(
            "extraction finished documentId="
                + documentId
                + " cellCount=3 outcome=done durationMs=25");
  }

  @Test
  void refusalLogsOneFailedLineWithTheCode(CapturedOutput output) {
    handler((id, pdf) -> new ExtractionResult.Refused(JobErrorCode.NEEDS_OCR)).handle(documentId);

    assertThat(handlerLines(output))
        .containsExactly(
            "extraction failed documentId="
                + documentId
                + " cellCount=0 outcome=needs_ocr durationMs=25");
  }

  @Test
  void exceptionMessagesFromTheExtractorOrTheWriteAreNeverLogged(CapturedOutput output) {
    handler(
            (id, pdf) -> {
              throw new IllegalStateException(SECRET);
            })
        .handle(documentId);
    writer.result =
        () -> {
          throw new IllegalStateException(SECRET);
        };
    handler((id, pdf) -> new ExtractionResult.Cells(TestCells.cells("FAKE-A", 1)))
        .handle(documentId);

    assertThat(output.getAll()).doesNotContain("ZZ-FAKE").doesNotContain("FAKE-A");
    assertThat(handlerLines(output))
        .containsExactly(
            "extraction failed documentId="
                + documentId
                + " cellCount=0 outcome=internal_error durationMs=25",
            "extraction failed documentId="
                + documentId
                + " cellCount=0 outcome=internal_error durationMs=25");
  }

  private static List<String> handlerLines(CapturedOutput output) {
    return output
        .getAll()
        .lines()
        .filter(line -> line.contains("extraction finished") || line.contains("extraction failed"))
        .map(line -> line.substring(line.indexOf("extraction f")))
        .map(line -> line.replaceAll("[\"}].*$", ""))
        .toList();
  }

  private ExtractionJobHandler handler(CellExtractor extractor) {
    return new ExtractionJobHandler(documents, extractor, writer, new TickingClock());
  }

  private static ExtractedCell validCell() {
    return new ExtractedCell(1, CellSection.SERVICES, 0, 0, "FAKE", BOX);
  }

  private static byte[] readAll(InputStream in) {
    try {
      return in.readAllBytes();
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  record Write(UUID documentId, List<ExtractedCell> cells) {}

  /** Records each write; returns or throws what the test set. */
  private static final class RecordingWriter extends RawCellWriter {
    final List<Write> calls = new ArrayList<>();
    Supplier<Boolean> result = () -> true;

    RecordingWriter() {
      super(null, null, null);
    }

    @Override
    public boolean replace(UUID documentId, List<ExtractedCell> cells) {
      calls.add(new Write(documentId, cells));
      return result.get();
    }
  }

  /** One stored document whose file holds {@code %PDF-fake}. */
  private static final class FakeDocuments implements DocumentStore {
    boolean missing;
    boolean closed;
    DocumentStorageException openFailure;

    @Override
    public Optional<InputStream> open(UUID documentId) {
      if (openFailure != null) {
        throw openFailure;
      }
      if (missing) {
        return Optional.empty();
      }
      return Optional.of(
          new ByteArrayInputStream("%PDF-fake".getBytes(StandardCharsets.US_ASCII)) {
            @Override
            public void close() throws IOException {
              closed = true;
              super.close();
            }
          });
    }

    @Override
    public Optional<StoredDocument> find(UUID documentId) {
      return missing
          ? Optional.empty()
          : Optional.of(
              new StoredDocument(documentId, DocumentKind.SBC, "0".repeat(64), 9, 1, false));
    }

    @Override
    public StoreResult store(DocumentKind kind, InputStream pdf) {
      throw new UnsupportedOperationException();
    }

    @Override
    public UploadLimits limits() {
      throw new UnsupportedOperationException();
    }
  }

  /** Each reading is 25 ms after the one before, so a duration measured over one call is 25. */
  private static final class TickingClock extends Clock {
    private Instant now = Instant.parse("2026-12-02T10:00:00Z");

    @Override
    public ZoneId getZone() {
      return ZoneOffset.UTC;
    }

    @Override
    public Clock withZone(ZoneId zone) {
      return this;
    }

    @Override
    public Instant instant() {
      Instant reading = now;
      now = now.plus(Duration.ofMillis(25));
      return reading;
    }
  }
}
