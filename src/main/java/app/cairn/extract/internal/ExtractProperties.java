package app.cairn.extract.internal;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotNull;
import java.nio.file.Path;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.util.unit.DataSize;
import org.springframework.validation.annotation.Validated;

/**
 * The isolated text extractor under {@code cairn.extract}. Invalid values stop startup.
 *
 * @param workDir owner-only folder for the temporary copy each extraction hands to its child;
 *     {@code application.yml} puts it at {@code extract} in the data directory
 * @param maxHeap heap limit of the child process, at least 64 MB; a document that needs more is
 *     refused as {@code decompression_limit}
 * @param maxOutput most bytes of output read from the child, 1 MB to 16 MB; more fails the attempt
 * @param parseTimeout longest one child may run, 1 second to 2 minutes, so the copy, the child, the
 *     drain and the kill wait finish well inside the job handler's 5-minute limit
 */
@Validated
@ConfigurationProperties("cairn.extract")
public record ExtractProperties(
    @NotNull Path workDir,
    @NotNull @DefaultValue("256MB") DataSize maxHeap,
    @NotNull @DefaultValue("4MB") DataSize maxOutput,
    @NotNull @DefaultValue("30s") Duration parseTimeout) {

  @AssertTrue(message = "cairn.extract.max-heap must be at least 64MB")
  public boolean isMaxHeapLargeEnough() {
    return maxHeap == null || maxHeap.toBytes() >= DataSize.ofMegabytes(64).toBytes();
  }

  @AssertTrue(message = "cairn.extract.max-output must be from 1MB to 16MB")
  public boolean isMaxOutputInRange() {
    return maxOutput == null
        || (maxOutput.toBytes() >= DataSize.ofMegabytes(1).toBytes()
            && maxOutput.toBytes() <= DataSize.ofMegabytes(16).toBytes());
  }

  @AssertTrue(message = "cairn.extract.parse-timeout must be from 1s to 2m")
  public boolean isParseTimeoutInRange() {
    return parseTimeout == null
        || (parseTimeout.compareTo(Duration.ofSeconds(1)) >= 0
            && parseTimeout.compareTo(Duration.ofMinutes(2)) <= 0);
  }
}
