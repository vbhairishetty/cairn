package app.cairn.extract.internal;

import static app.cairn.extract.internal.CellSection.COVERAGE_EXAMPLES;
import static app.cairn.extract.internal.CellSection.EXCLUDED_SERVICES;
import static app.cairn.extract.internal.CellSection.HEADER;
import static app.cairn.extract.internal.CellSection.IMPORTANT_QUESTIONS;
import static app.cairn.extract.internal.CellSection.OTHER;
import static app.cairn.extract.internal.CellSection.SERVICES;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import app.cairn.extract.internal.SectionLocator.Line;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Criteria 1, 2, 3 and 7: section rules over synthetic lines laid out like the real fixtures. */
class SectionLocatorTest {

  private static final String IQ = "Important Questions Answers Why This Matters:";
  private static final String COVERAGE = "About these Coverage Examples:";

  @Test
  void linesBeforeTheFirstHeadingAreTheHeader() {
    List<CellSection> sections =
        sections(
            new Line(1, "FAKE Health Plan: Summary of Benefits and Coverage"),
            new Line(1, "Coverage Period: FAKE"),
            new Line(1, IQ),
            new Line(1, "What is the overall deductible? FAKE"));

    assertThat(sections).containsExactly(HEADER, HEADER, IMPORTANT_QUESTIONS, IMPORTANT_QUESTIONS);
  }

  @Test
  void aLineThatMatchesNoHeadingKeepsTheCurrentSection() {
    List<CellSection> sections =
        sections(
            new Line(1, IQ),
            new Line(2, "FAKE Plan Summary page 2"),
            new Line(2, "All copayment and coinsurance costs shown in this chart are after FAKE"));

    assertThat(sections)
        .containsExactly(IMPORTANT_QUESTIONS, IMPORTANT_QUESTIONS, IMPORTANT_QUESTIONS);
  }

  @Test
  void kaiserServicesHeaderStartsAtTheCommonLineBeforeTheColumnHeader() {
    List<CellSection> sections =
        sections(
            new Line(1, IQ),
            new Line(1, "$0 See the Common Medical Events chart below for your costs"),
            new Line(2, "FAKE Plan Summary"),
            new Line(2, "Common Medical Limitations, Exceptions, & Other Important"),
            new Line(2, "Services You May Need"),
            new Line(2, "Event Network Provider Non-Network Provider Information"),
            new Line(2, "Emergency room care FAKE copay"));

    assertThat(sections)
        .containsExactly(
            IMPORTANT_QUESTIONS,
            IMPORTANT_QUESTIONS,
            IMPORTANT_QUESTIONS,
            SERVICES,
            SERVICES,
            SERVICES,
            SERVICES);
  }

  @Test
  void aetnaServicesHeaderStartsAtTheCommonLineBeforeTheColumnHeader() {
    List<CellSection> sections =
        sections(
            new Line(1, IQ),
            new Line(2, "FAKE page heading"),
            new Line(2, "Common Medical In-Network Out-of-Network Other Important"),
            new Line(2, "Event Services You May Need Provider Provider Limitations, Exceptions, &"),
            new Line(2, "Primary care visit FAKE"));

    assertThat(sections)
        .containsExactly(IMPORTANT_QUESTIONS, IMPORTANT_QUESTIONS, SERVICES, SERVICES, SERVICES);
  }

  @Test
  void premeraServicesHeaderStartsTwoLinesBeforeTheColumnHeader() {
    List<CellSection> sections =
        sections(
            new Line(1, IQ),
            new Line(2, "All copayment and coinsurance costs shown in this chart FAKE"),
            new Line(2, "Common  What You Will Pay"),
            new Line(2, "ther Important"),
            new Line(2, "Medical Event Services You May Need Network Provider FAKE"));

    assertThat(sections)
        .containsExactly(IMPORTANT_QUESTIONS, IMPORTANT_QUESTIONS, SERVICES, SERVICES, SERVICES);
  }

  @Test
  void theCommonLineIsFoundAtMostThreeLinesBack() {
    List<CellSection> sections =
        sections(
            new Line(1, IQ),
            new Line(2, "Common FAKE three back"),
            new Line(2, "filler one"),
            new Line(2, "filler two"),
            new Line(2, "Services You May Need"));

    assertThat(sections)
        .containsExactly(IMPORTANT_QUESTIONS, SERVICES, SERVICES, SERVICES, SERVICES);
  }

  @Test
  void aCommonLineFourLinesBackIsNotRetagged() {
    List<CellSection> sections =
        sections(
            new Line(1, IQ),
            new Line(2, "Common FAKE four back"),
            new Line(2, "filler one"),
            new Line(2, "filler two"),
            new Line(2, "filler three"),
            new Line(2, "Services You May Need"));

    assertThat(sections)
        .containsExactly(
            IMPORTANT_QUESTIONS,
            IMPORTANT_QUESTIONS,
            IMPORTANT_QUESTIONS,
            IMPORTANT_QUESTIONS,
            IMPORTANT_QUESTIONS,
            SERVICES);
  }

  @Test
  void theNearestCommonLineIsWhereTheSectionStarts() {
    List<CellSection> sections =
        sections(
            new Line(1, IQ),
            new Line(2, "Common FAKE farther"),
            new Line(2, "filler"),
            new Line(2, "Common FAKE nearer"),
            new Line(2, "Services You May Need"));

    assertThat(sections)
        .containsExactly(
            IMPORTANT_QUESTIONS, IMPORTANT_QUESTIONS, IMPORTANT_QUESTIONS, SERVICES, SERVICES);
  }

  @Test
  void theCommonLineMustBeOnTheSamePage() {
    List<CellSection> sections =
        sections(
            new Line(1, IQ),
            new Line(1, "Common FAKE at the page end"),
            new Line(2, "Services You May Need"));

    assertThat(sections).containsExactly(IMPORTANT_QUESTIONS, IMPORTANT_QUESTIONS, SERVICES);
  }

  @Test
  void commonMedicalEventAtTheLineStartStartsTheServices() {
    List<CellSection> sections =
        sections(new Line(1, IQ), new Line(2, "Common Medical Event"), new Line(2, "FAKE row"));

    assertThat(sections).containsExactly(IMPORTANT_QUESTIONS, SERVICES, SERVICES);
  }

  @Test
  void aRepeatedServicesHeaderOnALaterPageStaysInServices() {
    List<CellSection> sections =
        sections(
            new Line(1, IQ),
            new Line(2, "Common Medical In-Network"),
            new Line(2, "Event Services You May Need Provider"),
            new Line(2, "FAKE row"),
            new Line(3, "Common Medical In-Network"),
            new Line(3, "Event Services You May Need Provider"),
            new Line(3, "FAKE row"));

    assertThat(sections)
        .containsExactly(
            IMPORTANT_QUESTIONS, SERVICES, SERVICES, SERVICES, SERVICES, SERVICES, SERVICES);
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "Excluded Services & Other Covered Services:",
        "Services Your Plan Generally Does NOT Cover (Check your policy FAKE)"
      })
  void eitherExcludedServicesHeadingStartsTheExcludedServices(String heading) {
    List<CellSection> sections =
        sections(
            new Line(1, IQ),
            new Line(2, "Services You May Need"),
            new Line(4, heading),
            new Line(4, "Cosmetic surgery FAKE"));

    assertThat(sections)
        .containsExactly(IMPORTANT_QUESTIONS, SERVICES, EXCLUDED_SERVICES, EXCLUDED_SERVICES);
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "Your Rights to Continue Coverage: There are agencies FAKE",
        "Contact Information for Your Rights to Continue Coverage & Your Grievance FAKE",
        "Your Grievance and Appeals Rights: There are agencies FAKE",
        "Does this plan provide Minimum Essential Coverage? Yes",
        "Language Access Services:"
      })
  void eachNoticeHeadingStartsTheNotices(String heading) {
    List<CellSection> sections =
        sections(
            new Line(1, IQ),
            new Line(2, "Services You May Need"),
            new Line(4, "Excluded Services & Other Covered Services:"),
            new Line(5, heading),
            new Line(5, "FAKE notice text"));

    assertThat(sections)
        .containsExactly(IMPORTANT_QUESTIONS, SERVICES, EXCLUDED_SERVICES, OTHER, OTHER);
  }

  @Test
  void kaiserPageFourHoldsServicesExcludedServicesAndANotice() {
    List<CellSection> sections =
        sections(
            new Line(1, IQ),
            new Line(4, "Common Medical Limitations, Exceptions, & Other Important"),
            new Line(4, "Services You May Need"),
            new Line(4, "Hospice services FAKE"),
            new Line(4, "Excluded Services & Other Covered Services:"),
            new Line(4, "Services Your Plan Generally Does NOT Cover (Check FAKE)"),
            new Line(4, "• Cosmetic surgery FAKE"),
            new Line(4, "Your Rights to Continue Coverage: There are agencies FAKE"),
            new Line(4, "Your Grievance and Appeals Rights: There are agencies FAKE"),
            new Line(5, "FAKE notice continues"));

    assertThat(sections)
        .containsExactly(
            IMPORTANT_QUESTIONS,
            SERVICES,
            SERVICES,
            SERVICES,
            EXCLUDED_SERVICES,
            EXCLUDED_SERVICES,
            EXCLUDED_SERVICES,
            OTHER,
            OTHER,
            OTHER);
  }

  @Test
  void aHeadingWhoseRankIsLowerThanTheCurrentSectionIsIgnored() {
    List<CellSection> sections =
        sections(
            new Line(1, IQ),
            new Line(2, "Services You May Need"),
            new Line(4, "Excluded Services & Other Covered Services:"),
            new Line(4, "Important Questions FAKE repeated"),
            new Line(4, "Common Medical Event"),
            new Line(5, "Your Rights to Continue Coverage: FAKE"),
            new Line(5, "Excluded Services FAKE repeated"));

    assertThat(sections)
        .containsExactly(
            IMPORTANT_QUESTIONS,
            SERVICES,
            EXCLUDED_SERVICES,
            EXCLUDED_SERVICES,
            EXCLUDED_SERVICES,
            OTHER,
            OTHER);
  }

  @Test
  void aServicesColumnHeaderOnANoticePageDoesNotRetagEarlierLines() {
    List<CellSection> sections =
        sections(
            new Line(1, IQ),
            new Line(2, "Services You May Need"),
            new Line(5, "Your Rights to Continue Coverage: FAKE"),
            new Line(5, "Common FAKE line on the notice page"),
            new Line(5, "Services You May Need FAKE"),
            new Line(5, "FAKE notice text"));

    assertThat(sections).containsExactly(IMPORTANT_QUESTIONS, SERVICES, OTHER, OTHER, OTHER, OTHER);
  }

  @Test
  void coverageExamplesRunToTheEndOfTheHeadingPageAndTrailingPagesAreOther() {
    List<CellSection> sections =
        sections(
            new Line(1, IQ),
            new Line(5, "Language Access Services:"),
            new Line(7, COVERAGE),
            new Line(7, "Peg is Having a Baby FAKE"),
            new Line(7, "Total Example Cost FAKE"),
            new Line(8, "Assistive Technology FAKE"),
            new Line(8, "Important Questions FAKE on a notice page"));

    assertThat(sections)
        .containsExactly(
            IMPORTANT_QUESTIONS,
            OTHER,
            COVERAGE_EXAMPLES,
            COVERAGE_EXAMPLES,
            COVERAGE_EXAMPLES,
            OTHER,
            OTHER);
  }

  @Test
  void linesBeforeTheCoverageHeadingOnItsPageKeepTheirSection() {
    List<CellSection> sections =
        sections(
            new Line(1, IQ),
            new Line(6, "Language Access Services:"),
            new Line(6, "FAKE notice text"),
            new Line(6, COVERAGE),
            new Line(6, "Managing Joe FAKE"));

    assertThat(sections)
        .containsExactly(IMPORTANT_QUESTIONS, OTHER, OTHER, COVERAGE_EXAMPLES, COVERAGE_EXAMPLES);
  }

  @Test
  void coverageExamplesSpillOntoConsecutivePagesThatCarryAnExampleMarker() {
    List<CellSection> sections =
        sections(
            new Line(1, IQ),
            new Line(6, COVERAGE),
            new Line(6, "Total Example Cost FAKE"),
            new Line(7, "Mia FAKE fracture"),
            new Line(7, "This EXAMPLE event includes services like: FAKE"),
            new Line(8, "FAKE page heading"),
            new Line(8, "Total Example Cost FAKE"),
            new Line(9, "Notice of nondiscrimination FAKE"),
            new Line(10, "Total Example Cost FAKE after a gap"));

    assertThat(sections)
        .containsExactly(
            IMPORTANT_QUESTIONS,
            COVERAGE_EXAMPLES,
            COVERAGE_EXAMPLES,
            COVERAGE_EXAMPLES,
            COVERAGE_EXAMPLES,
            COVERAGE_EXAMPLES,
            COVERAGE_EXAMPLES,
            OTHER,
            OTHER);
  }

  @Test
  void aPageWithNoLinesEndsTheCoverageExamples() {
    List<CellSection> sections =
        sections(
            new Line(1, IQ),
            new Line(6, COVERAGE),
            new Line(8, "Total Example Cost FAKE after a blank page"));

    assertThat(sections).containsExactly(IMPORTANT_QUESTIONS, COVERAGE_EXAMPLES, OTHER);
  }

  @Test
  void splitWordsStillMatchBecauseWhitespaceIsRemoved() {
    List<CellSection> sections =
        sections(
            new Line(1, "FAKE header"),
            new Line(1, "Important Quest ions Answers"),
            new Line(7, "A bout these Coverage Examples:"),
            new Line(7, "Total Ex ample Cost FAKE"),
            new Line(8, "Total Example Cost FAKE"));

    assertThat(sections)
        .containsExactly(
            HEADER, IMPORTANT_QUESTIONS, COVERAGE_EXAMPLES, COVERAGE_EXAMPLES, COVERAGE_EXAMPLES);
  }

  @Test
  void matchingIgnoresCase() {
    List<CellSection> sections =
        sections(
            new Line(1, "FAKE header"),
            new Line(1, "IMPORTANT QUESTIONS"),
            new Line(2, "services you may need"),
            new Line(3, "ABOUT THESE COVERAGE EXAMPLES"));

    assertThat(sections).containsExactly(HEADER, IMPORTANT_QUESTIONS, SERVICES, COVERAGE_EXAMPLES);
  }

  @Test
  void aPhraseThatIsNotAtTheLineStartDoesNotStartASection() {
    List<CellSection> sections =
        sections(
            new Line(1, "FAKE header"),
            new Line(1, "$0 See the Common Medical Events chart below for your costs"),
            new Line(1, "Why this matters: Important Questions FAKE"),
            new Line(7, "FAKE these coverage examples are based on self-only coverage"),
            new Line(7, "See Excluded Services FAKE"),
            new Line(7, "FAKE Language Access Services"));

    assertThat(sections).containsOnly(HEADER);
  }

  @Test
  void headingsBesideAmpersandsAndCurlyApostrophesStillMatch() {
    List<CellSection> sections =
        sections(
            new Line(1, IQ),
            new Line(2, "Common Medical Limitations, Exceptions, & Other Important"),
            new Line(2, "Services You May Need"),
            new Line(2, "If you have a test FAKE doctor’s office"),
            new Line(4, "Excluded Services & Other Covered Services:"),
            new Line(5, "Your Grievance and Appeals Rights: the plan’s FAKE"));

    assertThat(sections)
        .containsExactly(
            IMPORTANT_QUESTIONS, SERVICES, SERVICES, SERVICES, EXCLUDED_SERVICES, OTHER);
  }

  @Test
  void theLocatorKeepsOneSectionPerLineInOrder() {
    List<Line> lines =
        List.of(new Line(1, "a"), new Line(1, IQ), new Line(2, "b"), new Line(2, COVERAGE));

    SectionLocator.Result result = SectionLocator.locate(lines);

    assertThat(result.sections()).hasSize(lines.size());
  }

  @Test
  void emptyInputIsNotAnSbcAndHasNoSections() {
    SectionLocator.Result result = SectionLocator.locate(List.of());

    assertThat(result.sections()).isEmpty();
    assertThat(result.isSbc()).isFalse();
  }

  @Test
  void oneLineIsTheHeaderAndNotAnSbc() {
    SectionLocator.Result result = SectionLocator.locate(List.of(new Line(1, "FAKE brochure")));

    assertThat(result.sections()).containsExactly(HEADER);
    assertThat(result.isSbc()).isFalse();
  }

  @Test
  void aFirstLineThatIsAHeadingStartsThatSection() {
    SectionLocator.Result result = SectionLocator.locate(List.of(new Line(1, IQ)));

    assertThat(result.sections()).containsExactly(IMPORTANT_QUESTIONS);
  }

  @Test
  void importantQuestionsAndCoverageExamplesWithoutServicesIsAnSbc() {
    SectionLocator.Result result =
        SectionLocator.locate(List.of(new Line(1, IQ), new Line(6, COVERAGE)));

    assertThat(result.isSbc()).isTrue();
  }

  @Test
  void importantQuestionsAndTheServicesColumnHeaderIsAnSbc() {
    SectionLocator.Result result =
        SectionLocator.locate(
            List.of(new Line(1, IQ), new Line(2, "Event Services You May Need Provider")));

    assertThat(result.isSbc()).isTrue();
  }

  @Test
  void commonMedicalEventAtTheLineStartCountsAsARequiredHeading() {
    SectionLocator.Result result =
        SectionLocator.locate(List.of(new Line(1, "Common Medical Event"), new Line(6, COVERAGE)));

    assertThat(result.isSbc()).isTrue();
  }

  @Test
  void requiredHeadingsCountWhateverTheirSectionRank() {
    SectionLocator.Result result =
        SectionLocator.locate(
            List.of(new Line(1, "FAKE header"), new Line(1, COVERAGE), new Line(9, IQ)));

    assertThat(result.sections()).containsExactly(HEADER, COVERAGE_EXAMPLES, OTHER);
    assertThat(result.isSbc()).isTrue();
  }

  @Test
  void onlyCoverageExamplesIsNotAnSbc() {
    SectionLocator.Result result =
        SectionLocator.locate(
            List.of(new Line(1, "FAKE Plan brochure"), new Line(1, COVERAGE), new Line(1, "x")));

    assertThat(result.isSbc()).isFalse();
  }

  @Test
  void theSameHeadingThreeTimesCountsOnce() {
    SectionLocator.Result result =
        SectionLocator.locate(List.of(new Line(1, IQ), new Line(2, IQ), new Line(3, IQ)));

    assertThat(result.isSbc()).isFalse();
  }

  @Test
  void phrasesNotAtTheLineStartDoNotCountAsRequiredHeadings() {
    SectionLocator.Result result =
        SectionLocator.locate(
            List.of(
                new Line(1, IQ),
                new Line(1, "$0 See the Common Medical Events chart below for your costs"),
                new Line(7, "FAKE these coverage examples are based on self-only coverage")));

    assertThat(result.isSbc()).isFalse();
  }

  @Test
  void twentyThousandLinesAreTaggedInLinearTime() {
    List<Line> lines = largeDocument(20_000);

    SectionLocator.Result result =
        assertTimeoutPreemptively(Duration.ofSeconds(5), () -> SectionLocator.locate(lines));

    assertThat(result.sections()).hasSize(20_000);
    assertThat(result.isSbc()).isTrue();
  }

  // Worst case for the back-fill and the page markers: services headers keep being accepted after
  // common lines, and every page carries an example marker.
  private static List<Line> largeDocument(int size) {
    List<Line> lines = new ArrayList<>(size);
    lines.add(new Line(1, IQ));
    while (lines.size() < size) {
      int page = 2 + lines.size() / 400;
      String text =
          switch (lines.size() % 5) {
            case 0 -> "Common FAKE";
            case 1 -> "Services You May Need";
            case 2 -> "Total Example Cost FAKE";
            case 3 -> "Important Questions FAKE";
            default -> "FAKE row " + lines.size();
          };
      lines.add(new Line(page, text));
    }
    return lines;
  }

  private static List<CellSection> sections(Line... lines) {
    return SectionLocator.locate(List.of(lines)).sections();
  }
}
