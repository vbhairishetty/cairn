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
 */
@Validated
@ConfigurationProperties("cairn.documents")
public record DocumentsProperties(
    @NotNull Path dataDir,
    @NotNull @DefaultValue("10MB") DataSize maxBytes,
    @Min(1) @DefaultValue("50") int maxPages,
    @NotNull @DefaultValue("30s") Duration parseTimeout) {

  @AssertTrue(message = "cairn.documents.max-bytes must be positive")
  public boolean isMaxBytesPositive() {
    return maxBytes == null || maxBytes.toBytes() > 0;
  }

  @AssertTrue(message = "cairn.documents.parse-timeout must be positive")
  public boolean isParseTimeoutPositive() {
    return parseTimeout == null || parseTimeout.isPositive();
  }
}
