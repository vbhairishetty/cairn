package app.cairn.documents.internal;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import java.nio.file.Path;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.util.unit.DataSize;
import org.springframework.validation.annotation.Validated;

/**
 * Upload storage and limits under {@code cairn.documents}. Invalid values stop startup.
 *
 * @param dataDir existing writable directory for stored files; checked by {@link LocalFileStore}
 * @param maxBytes largest accepted file
 * @param maxPages most pages an accepted PDF may have
 * @param parseTimeout longest time opening and counting the pages of a PDF may take
 * @param maxLiveParses most parses that may run at once, counting ones that ran past the time limit
 *     and are still running
 * @param parseSlotWait how long an upload waits for a free parse at the cap before it is refused as
 *     busy; 0 refuses at once * @param maxWaitingUploads most uploads that may wait for a parse at
 *     once; past that an upload is refused as busy without waiting; 0 means none wait
 * @param maxDecodedBytes most bytes the compressed streams of a PDF may expand to; checked before
 *     PDFBox opens the file
 */
@Validated
@ConfigurationProperties("cairn.documents")
public record DocumentsProperties(
    @NotNull Path dataDir,
    @NotNull @DefaultValue("10MB") DataSize maxBytes,
    @Min(1) @DefaultValue("50") int maxPages,
    @NotNull @DefaultValue("30s") Duration parseTimeout,
    @Min(1) @DefaultValue("2") int maxLiveParses,
    @NotNull @DefaultValue("10s") Duration parseSlotWait,
    @Min(0) @DefaultValue("4") int maxWaitingUploads,
    @NotNull @DefaultValue("64MB") DataSize maxDecodedBytes) {

  @AssertTrue(message = "cairn.documents.max-bytes must be positive")
  public boolean isMaxBytesPositive() {
    return maxBytes == null || maxBytes.toBytes() > 0;
  }

  @AssertTrue(message = "cairn.documents.max-decoded-bytes must be positive")
  public boolean isMaxDecodedBytesPositive() {
    return maxDecodedBytes == null || maxDecodedBytes.toBytes() > 0;
  }

  @AssertTrue(message = "cairn.documents.parse-slot-wait must not be negative")
  public boolean isParseSlotWaitNotNegative() {
    return parseSlotWait == null || !parseSlotWait.isNegative();
  }

  @AssertTrue(message = "cairn.documents.parse-timeout must be positive")
  public boolean isParseTimeoutPositive() {
    return parseTimeout == null || parseTimeout.isPositive();
  }
}
