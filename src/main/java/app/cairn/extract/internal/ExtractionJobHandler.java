package app.cairn.extract.internal;

import app.cairn.documents.DocumentStore;
import app.cairn.jobs.JobErrorCode;
import app.cairn.jobs.JobHandler;
import app.cairn.jobs.JobOutcome;
import app.cairn.jobs.JobType;
import java.io.IOException;
import java.io.InputStream;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.stereotype.Component;

/**
 * Runs an extraction job: opens the stored PDF, extracts its cells outside any transaction, checks
 * them, then has {@link RawCellWriter} replace the document's cells in one transaction. Every
 * failure keeps the previous cells. Logs one line per call with ids, a count, the outcome code and
 * the duration; never cell text, file names or exception messages (TM-08).
 */
@Component
@ConditionalOnBooleanProperty(name = "cairn.extract.handler-enabled", matchIfMissing = true)
class ExtractionJobHandler implements JobHandler {

  private static final Logger log = LoggerFactory.getLogger(ExtractionJobHandler.class);
  private static final JobOutcome INTERNAL_ERROR = JobOutcome.failure(JobErrorCode.INTERNAL_ERROR);

  private final DocumentStore documents;
  private final CellExtractor extractor;
  private final RawCellWriter writer;
  private final Clock clock;

  ExtractionJobHandler(
      DocumentStore documents, CellExtractor extractor, RawCellWriter writer, Clock clock) {
    this.documents = documents;
    this.extractor = extractor;
    this.writer = writer;
    this.clock = clock;
  }

  @Override
  public JobType type() {
    return JobType.EXTRACT;
  }

  @Override
  public JobOutcome handle(UUID documentId) {
    Instant start = clock.instant();
    Attempt attempt = attempt(documentId);
    long durationMs = Duration.between(start, clock.instant()).toMillis();
    switch (attempt.outcome()) {
      case JobOutcome.Succeeded s ->
          log.info(
              "extraction finished documentId={} cellCount={} outcome=done durationMs={}",
              documentId,
              attempt.cellCount(),
              durationMs);
      case JobOutcome.Failed f ->
          log.info(
              "extraction failed documentId={} cellCount=0 outcome={} durationMs={}",
              documentId,
              f.code().code(),
              durationMs);
    }
    return attempt.outcome();
  }

  // This is the outermost boundary for the extractor and the transaction, so any runtime exception
  // becomes a retryable internal_error. Messages and causes are dropped: they may quote the PDF.
  private Attempt attempt(UUID documentId) {
    ExtractionResult result;
    try {
      Optional<ExtractionResult> extracted = extract(documentId);
      if (extracted.isEmpty()) {
        return Attempt.failed();
      }
      result = extracted.get();
    } catch (IOException | RuntimeException e) {
      return Attempt.failed();
    }
    return switch (result) {
      case ExtractionResult.Refused refused -> new Attempt(JobOutcome.failure(refused.code()), 0);
      case ExtractionResult.Cells cells -> store(documentId, cells.cells());
    };
  }

  // Empty when no document has the id. The stream is closed here, whatever the extractor does.
  private Optional<ExtractionResult> extract(UUID documentId) throws IOException {
    Optional<InputStream> pdf = documents.open(documentId);
    if (pdf.isEmpty()) {
      return Optional.empty();
    }
    try (InputStream in = pdf.get()) {
      return Optional.of(Objects.requireNonNull(extractor.extract(documentId, in), "result"));
    }
  }

  private Attempt store(UUID documentId, List<ExtractedCell> cells) {
    try {
      CellValidator.requireValid(cells);
    } catch (InvalidCellsException e) {
      return Attempt.failed();
    }
    // The worker interrupts a call it stopped or timed out, and records that job's result itself.
    // isInterrupted() leaves the flag set for the worker's thread pool.
    if (Thread.currentThread().isInterrupted()) {
      return Attempt.failed();
    }
    try {
      return writer.replace(documentId, cells)
          ? new Attempt(JobOutcome.success(), cells.size())
          : Attempt.failed();
    } catch (RuntimeException e) {
      return Attempt.failed();
    }
  }

  private record Attempt(JobOutcome outcome, int cellCount) {
    static Attempt failed() {
      return new Attempt(INTERNAL_ERROR, 0);
    }
  }
}
