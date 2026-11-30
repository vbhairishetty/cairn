package app.cairn.documents;

import java.time.Duration;
import java.util.Objects;

/**
 * The configured upload limits, for messages that tell a user why a file was refused.
 *
 * @param maxBytes largest accepted file in bytes
 * @param maxPages most pages an accepted PDF may have
 * @param parseSlotWait how long an upload waits for a free parser before it is refused as busy
 * @param maxDecodedBytes most bytes the compressed streams of an accepted PDF may expand to
 */
public record UploadLimits(
    long maxBytes, int maxPages, Duration parseSlotWait, long maxDecodedBytes) {

  public UploadLimits {
    Objects.requireNonNull(parseSlotWait, "parseSlotWait");
  }
}
