package app.cairn.web.internal.logging;

import java.util.Map;
import java.util.regex.Pattern;

/**
 * Last line of defense against values reaching the logs (TM-08). Code must not log money, source
 * records or document text in the first place; this replaces what slips through.
 *
 * <p>Limits: it recognizes only dollar amounts (including the fullwidth and small dollar signs),
 * the print forms of {@code Money} and {@code SourceRef}, and free text longer than 20 characters
 * inside double, single or smart quotes. Unquoted text, amounts such as {@code 1500 USD} or {@code
 * EUR 40}, and text with an apostrophe inside single quotes pass through. So the convention is:
 * quote free text in log messages, and never log {@code getMessage()} or concatenate an exception.
 */
final class LogScrubber {

  // Print forms of records that carry values.
  private static final Map<String, String> RECORD_FORMS =
      Map.of(
          "Money[", "[money]",
          "DocumentCell[", "[source]",
          "UserEntered[", "[source]",
          "Assumption[", "[source]",
          "Computed[", "[source]");

  private static final Pattern AMOUNT =
      Pattern.compile("-?[$\\uFF04\\uFE69]\\s?\\d[\\d,]*(?:\\.\\d+)?");

  // Quoted text longer than 20 characters is treated as document text. Single quotes must not
  // touch a letter, so apostrophes in prose are left alone.
  private static final Pattern LONG_DOUBLE_QUOTED =
      Pattern.compile("[\"\u201c][^\"\u201c\u201d\\n]{21,}[\"\u201d]");
  private static final Pattern LONG_SINGLE_QUOTED =
      Pattern.compile("(?<![\\p{L}\\p{N}])'[^'\\n]{21,}'(?![\\p{L}\\p{N}])");

  private LogScrubber() {}

  static String scrub(String text) {
    if (text == null || text.isEmpty()) {
      return text;
    }
    String result = scrubRecordForms(text);
    result = AMOUNT.matcher(result).replaceAll("[amount]");
    result = LONG_DOUBLE_QUOTED.matcher(result).replaceAll("[text]");
    return LONG_SINGLE_QUOTED.matcher(result).replaceAll("[text]");
  }

  private static String scrubRecordForms(String text) {
    StringBuilder out = new StringBuilder(text.length());
    int position = 0;
    while (position < text.length()) {
      Map.Entry<String, String> form = formAt(text, position);
      if (form == null) {
        out.append(text.charAt(position));
        position++;
        continue;
      }
      out.append(form.getValue());
      position = endOfBrackets(text, position + form.getKey().length());
    }
    return out.toString();
  }

  private static Map.Entry<String, String> formAt(String text, int position) {
    if (position > 0 && Character.isLetterOrDigit(text.charAt(position - 1))) {
      return null;
    }
    for (Map.Entry<String, String> form : RECORD_FORMS.entrySet()) {
      if (text.startsWith(form.getKey(), position)) {
        return form;
      }
    }
    return null;
  }

  // Returns the index after the bracket that closes the one already opened, or the end of the
  // text when the form is not closed.
  private static int endOfBrackets(String text, int from) {
    int depth = 1;
    for (int i = from; i < text.length(); i++) {
      char c = text.charAt(i);
      if (c == '[') {
        depth++;
      } else if (c == ']') {
        depth--;
        if (depth == 0) {
          return i + 1;
        }
      }
    }
    return text.length();
  }
}
