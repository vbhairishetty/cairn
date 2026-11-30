package app.cairn.web.internal.logging;

import java.time.temporal.TemporalAccessor;
import org.springframework.boot.json.JsonWriter.Members;
import org.springframework.boot.json.JsonWriter.ValueProcessor;
import org.springframework.boot.logging.structured.StructuredLoggingJsonMembersCustomizer;

/**
 * Runs every value in a JSON log line through {@link LogScrubber}, including key-value pairs that
 * hold objects such as {@code Money}. The root (the whole event) is skipped. Numbers, booleans and
 * timestamps are left alone.
 */
public class ScrubbingJsonCustomizer implements StructuredLoggingJsonMembersCustomizer<Object> {

  @Override
  public void customize(Members<Object> members) {
    members.applyingValueProcessor(
        (ValueProcessor<Object>)
            (path, value) -> path.name().isEmpty() ? value : scrubValue(value));
  }

  private static Object scrubValue(Object value) {
    if (value == null
        || value instanceof Number
        || value instanceof Boolean
        || value instanceof TemporalAccessor) {
      return value;
    }
    return LogScrubber.scrub(String.valueOf(value));
  }
}
