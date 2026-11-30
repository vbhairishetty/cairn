package app.cairn;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.boot.json.JsonParserFactory;

/**
 * The values that must never appear in logs (TM-08), and a scan that reports them by name. It never
 * returns or prints a value, only the name or index of the one it found.
 */
public final class LogPrivacyScan {

  private static final Path GOLDEN =
      Path.of("src/test/resources/fixtures/sbc/kaiser-seattle-most-standard-2026.golden.json");

  // Print forms of records that carry values.
  private static final List<String> PRINT_FORMS =
      List.of("Money[amount=", "DocumentCell[", "UserEntered[", "Assumption[", "Computed[");

  // Obviously fake profile values.
  static final Map<String, String> PROFILE_VALUES =
      Map.of(
          "fake member id", "FAKE-MEMBER-000-TESTONLY",
          "fake person", "Testy McFakeperson",
          "fake birth date", "1900-01-01");

  private static final Map<String, String> DOCUMENT_VALUES = loadDocumentValues();

  private LogPrivacyScan() {}

  /** Golden source.text values longer than 20 characters, and dollar amounts of 4 or more. */
  static Map<String, String> documentValues() {
    return DOCUMENT_VALUES;
  }

  /** Returns the names of the forbidden values found in the text. */
  public static List<String> offences(String text) {
    List<String> found = new ArrayList<>();
    PRINT_FORMS.forEach(form -> flag(text, form, "record form " + form, found));
    PROFILE_VALUES.forEach((name, value) -> flag(text, value, "profile value: " + name, found));
    DOCUMENT_VALUES.forEach((name, value) -> flag(text, value, name, found));
    // The startup line writes these; Cairn turns it off. Only JSON log lines count, because the JVM
    // itself prints agent paths under the home directory in its own warnings.
    String logLines = String.join("\n", text.lines().filter(line -> line.startsWith("{")).toList());
    String userName = System.getProperty("user.name");
    if (userName != null && userName.length() > 3) {
      flag(logLines, userName, "os user name", found);
    }
    String userHome = System.getProperty("user.home");
    if (userHome != null && !userHome.isBlank()) {
      flag(logLines, userHome, "user home directory", found);
    }
    return found;
  }

  private static void flag(String text, String value, String name, List<String> found) {
    if (text.contains(value)) {
      found.add(name);
    }
  }

  private static Map<String, String> loadDocumentValues() {
    try {
      Map<String, String> found = new LinkedHashMap<>();
      collect(
          JsonParserFactory.getJsonParser().parseMap(Files.readString(GOLDEN)),
          found,
          new int[] {0});
      if (found.isEmpty()) {
        throw new IllegalStateException("no golden source values found");
      }
      return found;
    } catch (IOException e) {
      throw new UncheckedIOException("cannot read the golden file", e);
    }
  }

  private static void collect(Object node, Map<String, String> found, int[] index) {
    if (node instanceof Map<?, ?> map) {
      Object source = map.get("source");
      if (source instanceof Map<?, ?> sourceMap && sourceMap.get("text") instanceof String text) {
        if (text.length() > 20 || (text.startsWith("$") && text.length() >= 4)) {
          found.put("golden source.text #" + index[0]++, text);
        }
      }
      map.values().forEach(child -> collect(child, found, index));
    } else if (node instanceof List<?> list) {
      list.forEach(child -> collect(child, found, index));
    }
  }
}
