package app.cairn.extract.internal;

import app.cairn.extract.CellSection;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Finds the SBC section of each extracted line by its headings, not its position (design section
 * 3), and tells whether the document is an SBC at all: at least 2 of the 3 required headings
 * "Important Questions", "Common Medical Event" and "Coverage Examples". Pure logic in linear time;
 * it runs inside the extraction child, so it sees document text and never logs or throws it.
 *
 * <p>Every rule compares one normalized form, lower case with all whitespace removed, because
 * position-sorted extraction splits words ({@code A bout these}) and interleaves columns. The
 * "Common Medical Event" heading is detected through the {@code Services You May Need} column
 * header printed beside it in every SBC, since each layout splits the heading differently.
 */
final class SectionLocator {

  private static final List<String> NOTICES =
      List.of(
          "yourrightstocontinuecoverage",
          "contactinformationforyourrights",
          "yourgrievanceandappealsrights",
          "doesthisplanprovideminimumessentialcoverage",
          "languageaccessservices");
  private static final List<String> EXAMPLE_MARKERS =
      List.of("totalexamplecost", "thisexampleeventincludes");

  // How far back the services heading looks for the "Common" line that starts it.
  private static final int COMMON_LOOK_BACK = 3;

  private SectionLocator() {}

  /** One extracted line, already cleaned by the child, in reading order. */
  record Line(int page, String text) {}

  /** One section per input line, in the same order, and whether the document is an SBC. */
  record Result(List<CellSection> sections, boolean isSbc) {
    Result {
      sections = List.copyOf(sections);
    }
  }

  /** Sections move forward only in this order; a heading of a lower rank is ignored. */
  private enum Rank {
    HEADER(CellSection.HEADER),
    IMPORTANT_QUESTIONS(CellSection.IMPORTANT_QUESTIONS),
    SERVICES(CellSection.SERVICES),
    EXCLUDED_SERVICES(CellSection.EXCLUDED_SERVICES),
    NOTICES(CellSection.OTHER),
    COVERAGE_EXAMPLES(CellSection.COVERAGE_EXAMPLES),
    TRAILING(CellSection.OTHER);

    private final CellSection section;

    Rank(CellSection section) {
      this.section = section;
    }
  }

  /** Tags every line; never throws. Empty input has no sections and is not an SBC. */
  static Result locate(List<Line> lines) {
    List<String> normalized = new ArrayList<>(lines.size());
    Set<Integer> examplePages = new HashSet<>();
    for (Line line : lines) {
      String text = normalize(line.text());
      normalized.add(text);
      if (EXAMPLE_MARKERS.stream().anyMatch(text::contains)) {
        examplePages.add(line.page());
      }
    }
    Rank[] ranks = new Rank[lines.size()];
    Rank current = Rank.HEADER;
    int lastExamplePage = 0;
    boolean importantQuestions = false;
    boolean commonMedicalEvent = false;
    boolean coverageExamples = false;
    for (int i = 0; i < lines.size(); i++) {
      int page = lines.get(i).page();
      String text = normalized.get(i);
      importantQuestions |= isImportantQuestions(text);
      commonMedicalEvent |= isServices(text);
      coverageExamples |= isCoverageExamples(text);
      if (current == Rank.COVERAGE_EXAMPLES && page > lastExamplePage) {
        // Examples spill onto the next page only while each page carries an example marker.
        if (page == lastExamplePage + 1 && examplePages.contains(page)) {
          lastExamplePage = page;
        } else {
          current = Rank.TRAILING;
        }
      }
      Rank heading = heading(text);
      if (heading != null && heading.compareTo(current) >= 0) {
        if (heading == Rank.SERVICES) {
          startAtCommonLine(lines, normalized, ranks, i);
        }
        if (heading == Rank.COVERAGE_EXAMPLES && current != Rank.COVERAGE_EXAMPLES) {
          lastExamplePage = page;
        }
        current = heading;
      }
      ranks[i] = current;
    }
    List<CellSection> sections = new ArrayList<>(ranks.length);
    for (Rank rank : ranks) {
      sections.add(rank.section);
    }
    int required =
        (importantQuestions ? 1 : 0) + (commonMedicalEvent ? 1 : 0) + (coverageExamples ? 1 : 0);
    return new Result(sections, required >= 2);
  }

  // The services header starts at the "Common" line printed just above its column headers.
  private static void startAtCommonLine(
      List<Line> lines, List<String> normalized, Rank[] ranks, int heading) {
    int page = lines.get(heading).page();
    for (int k = heading - 1; k >= Math.max(0, heading - COMMON_LOOK_BACK); k--) {
      if (lines.get(k).page() != page) {
        return;
      }
      if (normalized.get(k).startsWith("common")) {
        for (int m = k; m < heading; m++) {
          if (ranks[m] == Rank.HEADER || ranks[m] == Rank.IMPORTANT_QUESTIONS) {
            ranks[m] = Rank.SERVICES;
          }
        }
        return;
      }
    }
  }

  // The heading a line starts, checked in rank order, or null.
  private static Rank heading(String text) {
    if (isImportantQuestions(text)) {
      return Rank.IMPORTANT_QUESTIONS;
    }
    if (isServices(text)) {
      return Rank.SERVICES;
    }
    if (text.startsWith("excludedservices")
        || text.startsWith("servicesyourplangenerallydoesnotcover")) {
      return Rank.EXCLUDED_SERVICES;
    }
    if (NOTICES.stream().anyMatch(text::startsWith)) {
      return Rank.NOTICES;
    }
    if (isCoverageExamples(text)) {
      return Rank.COVERAGE_EXAMPLES;
    }
    return null;
  }

  private static boolean isImportantQuestions(String text) {
    return text.startsWith("importantquestions");
  }

  private static boolean isServices(String text) {
    return text.contains("servicesyoumayneed") || text.startsWith("commonmedicalevent");
  }

  private static boolean isCoverageExamples(String text) {
    return text.startsWith("aboutthesecoverageexamples");
  }

  /** Lower case with Locale.ROOT and every whitespace character removed. */
  static String normalize(String text) {
    StringBuilder out = new StringBuilder(text.length());
    text.codePoints()
        .filter(c -> !Character.isWhitespace(c) && !Character.isSpaceChar(c))
        .forEach(out::appendCodePoint);
    return out.toString().toLowerCase(Locale.ROOT);
  }
}
