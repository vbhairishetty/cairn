package app.cairn.extract.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.SplittableRandom;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/**
 * T-028b criteria 2 to 6 and 9: the services table reader on synthetic runs and shapes, in the
 * displayed frame (y grows downward). Text is fake.
 */
@ExtendWith(OutputCaptureExtension.class)
class ServicesTableReaderTest {

  // Five columns: medical event, service, two networks, limitations.
  private static final double[] FIVE = {30, 130, 250, 370, 490, 590};
  private static final double[] SIX = {30, 130, 250, 350, 450, 550, 650};
  // Title row, then two service rows.
  private static final double[] ROWS = {100, 140, 170, 200};
  // Title row, then one service row.
  private static final double[] ONE_ROW = {100, 140, 170};
  // MATHEMATICAL BOLD CAPITAL A, one code point in two chars.
  private static final String BOLD_A = new String(Character.toChars(0x1D400));

  @Test
  void readsTheTitleRowAndEachServiceRowCellByCell() {
    List<TextRun> runs = new ArrayList<>(titleRuns(FIVE, 0, 115));
    runs.addAll(
        List.of(
            run(1, "If you visit", FIVE[0], 150),
            run(1, "Primary care visit", FIVE[1], 150),
            run(1, "FAKE-15 copay", FIVE[2], 150),
            run(1, "Not covered", FIVE[3], 150),
            run(1, "None", FIVE[4], 150),
            run(2, "Specialist visit", FIVE[1], 180),
            run(2, "FAKE-50 copay", FIVE[2], 180),
            run(2, "Not covered", FIVE[3], 180),
            run(2, "Prior approval", FIVE[4], 180)));

    Optional<List<TableCell>> cells = read(runs, table(FIVE, ROWS));

    assertThat(cells).isPresent();
    assertThat(texts(cells.get()))
        .containsExactly(
            "0 0 Common Medical Event",
            "0 1 Services You May Need",
            "0 2 Network Provider",
            "0 3 Out-of-Network Provider",
            "0 4 Limitations",
            "1 0 If you visit",
            "1 1 Primary care visit",
            "1 2 FAKE-15 copay",
            "1 3 Not covered",
            "1 4 None",
            "2 1 Specialist visit",
            "2 2 FAKE-50 copay",
            "2 3 Not covered",
            "2 4 Prior approval");
  }

  @Test
  void aCellsBoxIsTheUnionOfItsRuns() {
    List<TextRun> runs = new ArrayList<>(titleRuns(FIVE, 0, 115));
    runs.add(new TextRun(1, "Primary care", 135, 145, 180, 152));
    runs.add(new TextRun(2, "visit", 135, 154, 150, 161.5));

    List<TableCell> cells = read(runs, table(FIVE, ONE_ROW)).orElseThrow();

    assertThat(cells.getLast())
        .isEqualTo(new TableCell(1, 1, "Primary care visit", new Bbox(135, 145, 180, 161.5)));
  }

  @Test
  void aWrappedServiceLabelIsJoinedInLineOrder() {
    List<TextRun> runs = new ArrayList<>(titleRuns(FIVE, 0, 115));
    runs.add(run(2, "an injury or illness", FIVE[1], 156));
    runs.add(run(1, "Primary care visit to treat", FIVE[1], 145));
    runs.add(run(1, "FAKE-15 copay", FIVE[2], 150));

    List<TableCell> cells = read(runs, table(FIVE, ONE_ROW)).orElseThrow();

    assertThat(texts(cells))
        .contains("1 1 Primary care visit to treat an injury or illness", "1 2 FAKE-15 copay");
  }

  @Test
  void textCentredInATallCellBelongsToThatCell() {
    double[] rows = {100, 140, 240};
    List<TextRun> runs = new ArrayList<>(titleRuns(FIVE, 0, 115));
    runs.add(run(1, "Specialist visit", FIVE[1], 145));
    runs.add(run(2, "FAKE-50 copay", FIVE[2], 186));

    List<TableCell> cells = read(runs, table(FIVE, rows)).orElseThrow();

    assertThat(texts(cells)).contains("1 1 Specialist visit", "1 2 FAKE-50 copay");
  }

  @Test
  void cellsDrawnOnlyAsBordersAreRead() {
    List<PageShape> lines = new ArrayList<>();
    for (int r = 0; r + 1 < ROWS.length; r++) {
      lines.addAll(borders(FIVE, ROWS[r], ROWS[r + 1]));
    }
    for (double y : ROWS) {
      for (int c = 0; c + 1 < FIVE.length; c++) {
        lines.add(shape(FIVE[c], y - 0.25, FIVE[c + 1], y + 0.25));
      }
    }
    List<TextRun> runs = new ArrayList<>(titleRuns(FIVE, 1, 115));
    // A heading above and a footer below the table stretch the region over the outer borders.
    runs.add(run(0, "What You Will Pay", FIVE[2], 88));
    runs.add(run(2, "Specialist visit", FIVE[1], 150));
    runs.add(run(2, "FAKE-50 copay", FIVE[2], 150));
    runs.add(run(3, "Urgent care", FIVE[1], 180));
    runs.add(run(4, "Page 2 of 6", FIVE[4], 210));

    List<TableCell> cells = read(runs, lines).orElseThrow();

    assertThat(texts(cells))
        .endsWith("1 1 Specialist visit", "1 2 FAKE-50 copay", "2 1 Urgent care");
    assertThat(cells).extracting(TableCell::text).doesNotContain("What You Will Pay");
  }

  @Test
  void aWhatYouWillPayHeadingAboveTheNetworkTitlesJoinsTheTitleRow() {
    List<PageShape> shapes = new ArrayList<>(grid(FIVE, new double[] {140, 170}));
    for (int c : new int[] {0, 1, 4}) {
      shapes.add(shape(FIVE[c], 100, FIVE[c + 1], 140));
    }
    shapes.add(shape(FIVE[2], 100, FIVE[4], 115));
    shapes.add(shape(FIVE[2], 115, FIVE[3], 140));
    shapes.add(shape(FIVE[3], 115, FIVE[4], 140));
    shapes.addAll(borders(FIVE, 100, 170));
    List<TextRun> runs = new ArrayList<>(titleRuns(FIVE, 1, 125));
    runs.add(run(0, "What You Will Pay", FIVE[2] + 40, 104));
    runs.add(run(2, "Specialist visit", FIVE[1], 150));
    runs.add(run(2, "FAKE-50 copay", FIVE[2], 150));

    List<TableCell> cells = read(runs, shapes).orElseThrow();

    assertThat(texts(cells))
        .containsExactly(
            "0 0 Common Medical Event",
            "0 1 Services You May Need",
            "0 2 What You Will Pay Network Provider",
            "0 3 Out-of-Network Provider",
            "0 4 Limitations",
            "1 1 Specialist visit",
            "1 2 FAKE-50 copay");
  }

  @Test
  void aRowWithAnEmptyServiceCellRightAfterTheTitleIsTheContinuationRow() {
    double[] rows = {100, 140, 160, 190};
    List<TextRun> runs = new ArrayList<>(titleRuns(FIVE, 0, 115));
    runs.add(run(1, "attention", FIVE[0], 145));
    runs.add(run(1, "carried over.", FIVE[4], 145));
    runs.add(run(2, "Urgent care", FIVE[1], 170));
    runs.add(run(2, "FAKE-15 copay", FIVE[2], 170));

    List<TableCell> cells = read(runs, table(FIVE, rows)).orElseThrow();

    assertThat(texts(cells))
        .endsWith("1 0 attention", "1 4 carried over.", "2 1 Urgent care", "2 2 FAKE-15 copay");
  }

  @Test
  void aCellReachingIntoTheContinuationRowByAtMostTheMinimumCellHeightStaysInItsOwnRow() {
    double[] rows = {100, 140, 160, 190};
    List<PageShape> shapes = new ArrayList<>();
    for (int c : new int[] {0, 1, 3, 4}) {
      shapes.addAll(column(FIVE, c, rows));
    }
    shapes.addAll(column(FIVE, 2, new double[] {100, 140, 159.6, 190}));
    shapes.addAll(borders(FIVE, 100, 190));
    List<TextRun> runs = new ArrayList<>(titleRuns(FIVE, 0, 115));
    runs.add(run(1, "carried over.", FIVE[4], 145));
    runs.add(run(2, "Urgent care", FIVE[1], 170));
    runs.add(run(2, "FAKE-15 copay", FIVE[2], 170));

    List<TableCell> cells = read(runs, shapes).orElseThrow();

    assertThat(texts(cells)).endsWith("1 4 carried over.", "2 1 Urgent care", "2 2 FAKE-15 copay");
  }

  @Test
  void aShapeReachingIntoTheRegionIsUsedEvenWhenItsMiddleIsAboveTheFirstRun() {
    List<PageShape> shapes = new ArrayList<>(grid(FIVE, new double[] {140, 170}));
    for (int c : new int[] {0, 1, 4}) {
      shapes.add(shape(FIVE[c], 100, FIVE[c + 1], 140));
    }
    // The heading's rectangle has its middle at 107.5, above the top of the heading's run.
    shapes.add(shape(FIVE[2], 100, FIVE[4], 115));
    shapes.add(shape(FIVE[2], 115, FIVE[3], 140));
    shapes.add(shape(FIVE[3], 115, FIVE[4], 140));
    shapes.addAll(borders(FIVE, 100, 170));
    List<TextRun> runs = new ArrayList<>(titleRuns(FIVE, 1, 125));
    runs.add(new TextRun(0, "What You Will Pay", 295, 108, 363, 114.5));
    runs.add(run(2, "Specialist visit", FIVE[1], 150));

    List<TableCell> cells = read(runs, shapes).orElseThrow();

    assertThat(texts(cells)).contains("0 2 What You Will Pay Network Provider");
  }

  @Test
  void aMedicalEventCellSpanningSeveralRowsIsEmittedOnceInItsFirstRow() {
    List<PageShape> shapes = new ArrayList<>();
    for (int c = 1; c < 5; c++) {
      shapes.addAll(column(FIVE, c, ROWS));
    }
    shapes.add(shape(FIVE[0], 100, FIVE[1], 140));
    shapes.add(shape(FIVE[0], 140, FIVE[1], 200));
    shapes.addAll(borders(FIVE, 100, 200));
    List<TextRun> runs = new ArrayList<>(titleRuns(FIVE, 0, 115));
    runs.add(run(1, "Primary care visit", FIVE[1], 150));
    runs.add(run(2, "If you visit", FIVE[0], 175));
    runs.add(run(2, "Specialist visit", FIVE[1], 180));

    List<TableCell> cells = read(runs, shapes).orElseThrow();

    assertThat(texts(cells))
        .endsWith("1 0 If you visit", "1 1 Primary care visit", "2 1 Specialist visit");
  }

  @Test
  void aCellReachingIntoTheNextRowByAtMostTheMinimumCellHeightJoinsTheRowItOverlapsMost() {
    List<PageShape> shapes = new ArrayList<>();
    for (int c = 0; c < 4; c++) {
      shapes.addAll(column(FIVE, c, ROWS));
    }
    shapes.addAll(column(FIVE, 4, new double[] {100, 140, 172.5, 200}));
    shapes.addAll(borders(FIVE, 100, 200));
    List<TextRun> runs = new ArrayList<>(titleRuns(FIVE, 0, 115));
    runs.add(run(1, "Primary care visit", FIVE[1], 150));
    runs.add(run(1, "None", FIVE[4], 150));
    runs.add(run(2, "Specialist visit", FIVE[1], 180));
    runs.add(run(2, "Prior approval", FIVE[4], 184));

    List<TableCell> cells = read(runs, shapes).orElseThrow();

    assertThat(texts(cells)).endsWith("1 4 None", "2 1 Specialist visit", "2 4 Prior approval");
  }

  @Test
  void aLimitationsCellSpanningSeveralRowsIsEmittedOnceInItsFirstRow() {
    List<PageShape> shapes = new ArrayList<>();
    for (int c = 0; c < 4; c++) {
      shapes.addAll(column(FIVE, c, ROWS));
    }
    shapes.add(shape(FIVE[4], 100, FIVE[5], 140));
    shapes.add(shape(FIVE[4], 140, FIVE[5], 200));
    shapes.addAll(borders(FIVE, 100, 200));
    List<TextRun> runs = new ArrayList<>(titleRuns(FIVE, 0, 115));
    runs.add(run(1, "Primary care visit", FIVE[1], 150));
    runs.add(run(2, "Shared note", FIVE[4], 182));
    runs.add(run(2, "Specialist visit", FIVE[1], 180));

    List<TableCell> cells = read(runs, shapes).orElseThrow();

    assertThat(texts(cells))
        .endsWith("1 1 Primary care visit", "1 4 Shared note", "2 1 Specialist visit");
  }

  @Test
  void aLimitationsCellOverlappingTheSecondRowMoreStillGoesInTheFirst() {
    double[] rows = {100, 140, 170, 230};
    List<PageShape> shapes = new ArrayList<>();
    for (int c = 0; c < 4; c++) {
      shapes.addAll(column(FIVE, c, rows));
    }
    // Overlaps the first service row by 30 points and the second by 60.
    shapes.add(shape(FIVE[4], 100, FIVE[5], 140));
    shapes.add(shape(FIVE[4], 140, FIVE[5], 230));
    shapes.addAll(borders(FIVE, 100, 230));
    List<TextRun> runs = new ArrayList<>(titleRuns(FIVE, 0, 115));
    runs.add(run(1, "Primary care visit", FIVE[1], 150));
    runs.add(run(2, "Specialist visit", FIVE[1], 195));
    runs.add(run(2, "Shared note", FIVE[4], 195));

    List<TableCell> cells = read(runs, shapes).orElseThrow();

    assertThat(texts(cells))
        .endsWith("1 1 Primary care visit", "1 4 Shared note", "2 1 Specialist visit");
  }

  @Test
  void threeNetworkColumnsMakeSixColumns() {
    List<TextRun> runs = new ArrayList<>(titleRuns(SIX, 0, 115));
    runs.add(run(1, "Primary care visit", SIX[1], 150));
    runs.add(run(1, "FAKE-10", SIX[2], 150));
    runs.add(run(1, "FAKE-20", SIX[3], 150));
    runs.add(run(1, "FAKE-30", SIX[4], 150));
    runs.add(run(1, "None", SIX[5], 150));

    List<TableCell> cells = read(runs, table(SIX, ONE_ROW)).orElseThrow();

    assertThat(texts(cells))
        .endsWith(
            "1 1 Primary care visit", "1 2 FAKE-10", "1 3 FAKE-20", "1 4 FAKE-30", "1 5 None");
  }

  @Test
  void aFooterBelowTheTableIsInNoCell() {
    List<TextRun> runs = new ArrayList<>(titleRuns(FIVE, 0, 115));
    runs.add(run(1, "Primary care visit", FIVE[1], 150));
    runs.add(run(3, "Page 2 of 6", FIVE[4], 300));

    List<TableCell> cells = read(runs, table(FIVE, ONE_ROW)).orElseThrow();

    assertThat(cells).extracting(TableCell::text).doesNotContain("Page 2 of 6");
    assertThat(texts(cells)).endsWith("1 1 Primary care visit");
  }

  @Test
  void twoRunsOfOneLineInOneCellAreJoinedInXOrder() {
    List<TextRun> runs = new ArrayList<>(titleRuns(FIVE, 0, 115));
    runs.add(run(1, "Primary care visit", FIVE[1], 150));
    runs.add(new TextRun(1, "copay", 300, 150, 330, 157));
    runs.add(new TextRun(1, "FAKE-15", 255, 149, 290, 158));

    List<TableCell> cells = read(runs, table(FIVE, ONE_ROW)).orElseThrow();

    assertThat(texts(cells)).endsWith("1 1 Primary care visit", "1 2 FAKE-15 copay");
  }

  @Test
  void cellsWithNoTextAreNotEmitted() {
    List<TextRun> runs = new ArrayList<>(titleRuns(FIVE, 0, 115));
    runs.add(run(1, "Primary care visit", FIVE[1], 150));
    runs.add(run(2, "Specialist visit", FIVE[1], 180));

    List<TableCell> cells = read(runs, table(FIVE, ROWS)).orElseThrow();

    assertThat(texts(cells))
        .endsWith("0 4 Limitations", "1 1 Primary care visit", "2 1 Specialist visit");
  }

  @Test
  void exactly2000CodePointsInACellIsRead() {
    List<TextRun> runs = new ArrayList<>(titleRuns(FIVE, 0, 115));
    runs.add(run(1, "Primary care visit", FIVE[1], 150));
    runs.add(new TextRun(1, "x".repeat(1_000), 255, 150, 360, 157));
    runs.add(new TextRun(2, "y".repeat(999), 255, 158, 360, 165));

    assertThat(read(runs, table(FIVE, ONE_ROW))).isPresent();
  }

  @Test
  void exactly60ServiceRowsAreRead() {
    assertThat(read(serviceRows(60), table(FIVE, rowEdges(60)))).isPresent();
  }

  // Criterion 6: each trigger falls back.

  @Test
  void fourColumnsFallBack() {
    double[] four = {30, 130, 250, 370, 490};

    List<TextRun> runs = new ArrayList<>(titleRuns(four, 0, 115));
    runs.add(run(1, "Primary care visit", four[1], 150));

    assertThat(read(runs, table(four, ONE_ROW))).isEmpty();
  }

  @Test
  void sevenColumnsFallBack() {
    double[] seven = {30, 130, 250, 320, 390, 460, 530, 600};

    List<TextRun> runs = new ArrayList<>(titleRuns(seven, 0, 115));
    runs.add(run(1, "Primary care visit", seven[1], 150));

    assertThat(read(runs, table(seven, ONE_ROW))).isEmpty();
  }

  @Test
  void aFirstServiceCellThatIsNotTheTitleFallsBack() {
    List<TextRun> runs = new ArrayList<>(titleRuns(FIVE, 0, 115));
    runs.set(1, run(0, "Services You May Use", FIVE[1], 115));
    runs.add(run(1, "Primary care visit", FIVE[1], 150));

    assertThat(read(runs, table(FIVE, ONE_ROW))).isEmpty();
  }

  @Test
  void anEmptyFirstServiceCellAboveTheTitleFallsBack() {
    double[] rows = {80, 100, 140, 170};
    List<TextRun> runs = new ArrayList<>(titleRuns(FIVE, 1, 115));
    // Left of the table, so outside it; it only stretches the region up to the empty cell.
    runs.add(new TextRun(0, "FAKE side note", 5, 85, 25, 92));
    runs.add(run(2, "Primary care visit", FIVE[1], 150));

    assertThat(read(runs, table(FIVE, rows))).isEmpty();
  }

  @Test
  void anEmptyServiceCellAfterTheContinuationRowFallsBack() {
    double[] rows = {100, 140, 160, 190, 220};
    List<TextRun> runs = new ArrayList<>(titleRuns(FIVE, 0, 115));
    runs.add(run(1, "carried", FIVE[4], 145));
    runs.add(run(3, "Urgent care", FIVE[1], 200));

    assertThat(read(runs, table(FIVE, rows))).isEmpty();
  }

  @Test
  void anEmptyServiceCellBetweenServiceRowsFallsBack() {
    double[] rows = {100, 140, 170, 200, 230};
    List<TextRun> runs = new ArrayList<>(titleRuns(FIVE, 0, 115));
    runs.add(run(1, "Primary care visit", FIVE[1], 150));
    runs.add(run(2, "FAKE-15 copay", FIVE[2], 180));
    runs.add(run(3, "Urgent care", FIVE[1], 210));

    assertThat(read(runs, table(FIVE, rows))).isEmpty();
  }

  @Test
  void aRunInAGapOfThreePointsBetweenCellsFallsBack() {
    List<PageShape> shapes = new ArrayList<>();
    for (int c = 0; c < 5; c++) {
      shapes.addAll(column(FIVE, c, ROWS));
    }
    // Column 2's second row starts 3 points lower, leaving a gap that is not a cell.
    shapes.removeIf(s -> s.x0() == FIVE[2] && s.y0() == 140);
    shapes.add(shape(FIVE[2], 143, FIVE[3], 170));
    shapes.addAll(borders(FIVE, 100, 200));
    List<TextRun> runs = new ArrayList<>(titleRuns(FIVE, 0, 115));
    runs.add(run(1, "Primary care visit", FIVE[1], 150));
    runs.add(new TextRun(1, "FAKE", 255, 139, 280, 144));

    assertThat(read(runs, shapes)).isEmpty();
  }

  @Test
  void aRunCrossingAColumnBoundaryFallsBack() {
    List<TextRun> runs = new ArrayList<>(titleRuns(FIVE, 0, 115));
    runs.add(run(1, "Primary care visit", FIVE[1], 150));
    // One run from 2 points left of boundary 370 into the next column.
    runs.add(new TextRun(1, "FAKE-15 copay FAKE-60 copay", 255, 150, FIVE[3] + 50, 157));

    assertThat(read(runs, table(FIVE, ONE_ROW))).isEmpty();
  }

  @Test
  void aTitleRowHeadingSpanningBothNetworkColumnsIsRead() {
    List<PageShape> shapes = new ArrayList<>(grid(FIVE, new double[] {140, 170}));
    for (int c : new int[] {0, 1, 4}) {
      shapes.add(shape(FIVE[c], 100, FIVE[c + 1], 140));
    }
    shapes.add(shape(FIVE[2], 100, FIVE[4], 115));
    shapes.add(shape(FIVE[2], 115, FIVE[3], 140));
    shapes.add(shape(FIVE[3], 115, FIVE[4], 140));
    shapes.addAll(borders(FIVE, 100, 170));
    List<TextRun> runs = new ArrayList<>(titleRuns(FIVE, 1, 125));
    // Centred over both network columns, so it crosses boundary 370 by 70 points.
    runs.add(new TextRun(0, "What You Will Pay", 300, 104, 440, 111));
    runs.add(run(2, "Specialist visit", FIVE[1], 150));

    List<TableCell> cells = read(runs, shapes).orElseThrow();

    assertThat(texts(cells)).contains("0 2 What You Will Pay Network Provider");
  }

  @Test
  void aTitleRowRunStraddlingFromANetworkColumnIntoTheLimitationsColumnFallsBack() {
    List<TextRun> runs = new ArrayList<>(titleRuns(FIVE, 0, 115));
    runs.set(3, new TextRun(0, "Out-of-Network Provider", 375, 115, FIVE[4] + 10, 122));
    runs.add(run(1, "Primary care visit", FIVE[1], 150));

    assertThat(read(runs, table(FIVE, ONE_ROW))).isEmpty();
  }

  @Test
  void aTitleRowRunStraddlingFromTheServiceColumnIntoANetworkColumnFallsBack() {
    List<TextRun> runs = new ArrayList<>(titleRuns(FIVE, 0, 115));
    runs.set(1, new TextRun(0, "Services You May Need", 135, 115, FIVE[2] + 10, 122));
    runs.add(run(1, "Primary care visit", FIVE[1], 150));

    assertThat(read(runs, table(FIVE, ONE_ROW))).isEmpty();
  }

  @Test
  void aRunEndingWithinTheSpanToleranceOfItsBoundaryIsRead() {
    List<TextRun> runs = new ArrayList<>(titleRuns(FIVE, 0, 115));
    runs.add(run(1, "Primary care visit", FIVE[1], 150));
    runs.add(new TextRun(1, "FAKE-15 copay", 255, 150, FIVE[3] + 3, 157));

    assertThat(read(runs, table(FIVE, ONE_ROW))).isPresent();
  }

  @Test
  void aRunCrossingTheBottomOfItsCellFallsBack() {
    List<TextRun> runs = new ArrayList<>(titleRuns(FIVE, 0, 115));
    runs.add(run(1, "Primary care visit", FIVE[1], 150));
    runs.add(run(2, "Specialist visit", FIVE[1], 180));
    // Its middle (166.5) is in row 1, but it reaches 3 points into row 2.
    runs.add(new TextRun(1, "FAKE-15 copay", 255, 160, 300, 173));

    assertThat(read(runs, table(FIVE, ROWS))).isEmpty();
  }

  @Test
  void aRunReachingPastItsCellByAtMostTheEdgeMergeIsRead() {
    List<TextRun> runs = new ArrayList<>(titleRuns(FIVE, 0, 115));
    runs.add(run(1, "Primary care visit", FIVE[1], 150));
    runs.add(run(2, "Specialist visit", FIVE[1], 180));
    runs.add(new TextRun(1, "FAKE-15 copay", 255, 160, 300, 171));

    assertThat(read(runs, table(FIVE, ROWS))).isPresent();
  }

  @Test
  void twoTextCellsInOneRowAndColumnFallBack() {
    List<PageShape> shapes = new ArrayList<>();
    for (int c : new int[] {0, 1, 3, 4}) {
      shapes.addAll(column(FIVE, c, ROWS));
    }
    shapes.addAll(column(FIVE, 2, new double[] {100, 140, 155, 170, 200}));
    shapes.addAll(borders(FIVE, 100, 200));
    List<TextRun> runs = new ArrayList<>(titleRuns(FIVE, 0, 115));
    runs.add(run(1, "Primary care visit", FIVE[1], 145));
    runs.add(run(1, "FAKE-15", FIVE[2], 144));
    runs.add(run(2, "copay", FIVE[2], 158));

    assertThat(read(runs, shapes)).isEmpty();
  }

  @Test
  void aNetworkCellSpanningTwoServiceRowsFallsBack() {
    List<PageShape> shapes = new ArrayList<>();
    for (int c : new int[] {0, 1, 3, 4}) {
      shapes.addAll(column(FIVE, c, ROWS));
    }
    shapes.add(shape(FIVE[2], 100, FIVE[3], 140));
    shapes.add(shape(FIVE[2], 140, FIVE[3], 200));
    shapes.addAll(borders(FIVE, 100, 200));
    List<TextRun> runs = new ArrayList<>(titleRuns(FIVE, 0, 115));
    runs.add(run(1, "Primary care visit", FIVE[1], 150));
    runs.add(run(2, "Specialist visit", FIVE[1], 180));
    runs.add(run(2, "FAKE-15 copay", FIVE[2], 168));

    assertThat(read(runs, shapes)).isEmpty();
  }

  @Test
  void aNetworkCellSpanningTheContinuationRowAndTheNextServiceRowFallsBack() {
    double[] rows = {100, 140, 160, 190};
    List<PageShape> shapes = new ArrayList<>();
    for (int c : new int[] {0, 1, 3, 4}) {
      shapes.addAll(column(FIVE, c, rows));
    }
    shapes.add(shape(FIVE[2], 100, FIVE[3], 140));
    shapes.add(shape(FIVE[2], 140, FIVE[3], 190));
    shapes.addAll(borders(FIVE, 100, 190));
    List<TextRun> runs = new ArrayList<>(titleRuns(FIVE, 0, 115));
    runs.add(run(1, "carried over.", FIVE[4], 145));
    runs.add(run(2, "Urgent care", FIVE[1], 170));
    runs.add(run(2, "FAKE-15 copay", FIVE[2], 170));

    assertThat(read(runs, shapes)).isEmpty();
  }

  @Test
  void aNetworkCellSpanningTheTitleRowAndTheFirstServiceRowFallsBack() {
    List<PageShape> shapes = new ArrayList<>();
    for (int c : new int[] {0, 1, 3, 4}) {
      shapes.addAll(column(FIVE, c, ONE_ROW));
    }
    // Its middle (132.5) lies in the title row, and it reaches 25 points into the service row.
    shapes.add(shape(FIVE[2], 100, FIVE[3], 165));
    shapes.addAll(borders(FIVE, 100, 170));
    List<TextRun> runs = new ArrayList<>(titleRuns(FIVE, 0, 115));
    runs.add(run(1, "Primary care visit", FIVE[1], 150));
    runs.add(run(1, "FAKE-15 copay", FIVE[2], 150));

    assertThat(read(runs, shapes)).isEmpty();
  }

  @Test
  void aCellOf2000CodePointsWithSurrogatePairsIsRead() {
    List<TextRun> runs = new ArrayList<>(titleRuns(FIVE, 0, 115));
    runs.add(run(1, "Primary care visit", FIVE[1], 150));
    // 999 copies, a space and 1,000 copies: 2,000 code points in 3,999 chars.
    runs.add(new TextRun(1, BOLD_A.repeat(999), 255, 150, 360, 157));
    runs.add(new TextRun(2, BOLD_A.repeat(1_000), 255, 158, 360, 165));

    List<TableCell> cells = read(runs, table(FIVE, ONE_ROW)).orElseThrow();

    String text = cells.getLast().text();
    assertThat(text.codePointCount(0, text.length())).isEqualTo(2_000);
    assertThat(text.length()).isEqualTo(3_999);
  }

  @Test
  void aCellOf2001CodePointsWithSurrogatePairsFallsBack() {
    List<TextRun> runs = new ArrayList<>(titleRuns(FIVE, 0, 115));
    runs.add(run(1, "Primary care visit", FIVE[1], 150));
    runs.add(new TextRun(1, BOLD_A.repeat(1_000), 255, 150, 360, 157));
    runs.add(new TextRun(2, BOLD_A.repeat(1_000), 255, 158, 360, 165));

    assertThat(read(runs, table(FIVE, ONE_ROW))).isEmpty();
  }

  @Test
  void aTextCellBelowEveryServiceRowFallsBack() {
    List<PageShape> shapes = new ArrayList<>(table(FIVE, ROWS));
    shapes.add(shape(FIVE[4], 200, FIVE[5], 230));
    List<TextRun> runs = new ArrayList<>(titleRuns(FIVE, 0, 115));
    runs.add(run(1, "Primary care visit", FIVE[1], 150));
    runs.add(run(2, "Specialist visit", FIVE[1], 180));
    runs.add(run(3, "Stray note", FIVE[4], 210));

    assertThat(read(runs, shapes)).isEmpty();
  }

  @Test
  void moreThan60ServiceRowsFallBack() {
    assertThat(read(serviceRows(61), table(FIVE, rowEdges(61)))).isEmpty();
  }

  @Test
  void aCellOver2000CodePointsFallsBack() {
    List<TextRun> runs = new ArrayList<>(titleRuns(FIVE, 0, 115));
    runs.add(run(1, "Primary care visit", FIVE[1], 150));
    runs.add(new TextRun(1, "x".repeat(1_000), 255, 150, 360, 157));
    runs.add(new TextRun(2, "y".repeat(1_000), 255, 158, 360, 165));

    assertThat(read(runs, table(FIVE, ROWS))).isEmpty();
  }

  @Test
  void noRunsFallBack() {
    assertThat(read(List.of(), table(FIVE, ROWS))).isEmpty();
  }

  @Test
  void noShapesFallBack() {
    assertThat(read(titleRuns(FIVE, 0, 115), List.of())).isEmpty();
  }

  @Test
  void anExceptionInsideTheReaderFallsBack() {
    List<TextRun> runs = new ArrayList<>(titleRuns(FIVE, 0, 115));
    runs.add(null);

    assertThat(read(runs, table(FIVE, ROWS))).isEmpty();
  }

  // Criterion 9: hostile input stays bounded, throws nothing and logs nothing.

  @Test
  void twentyThousandShapesAndFiveThousandRunsAreReadInUnderFiveSecondsQuietly(
      CapturedOutput output) {
    double[] rows = rowEdges(ShapeCollector.MAX_SUBPATHS / 5 - 1);
    List<PageShape> shapes = grid(FIVE, rows);
    List<TextRun> runs = new ArrayList<>(titleRuns(FIVE, 0, 115));
    SplittableRandom random = new SplittableRandom(28);
    for (int i = runs.size(); i < 5_000; i++) {
      int row = 1 + random.nextInt(rows.length - 2);
      runs.add(run(row, "FAKE " + i, FIVE[random.nextInt(5)], rows[row] + 2));
    }
    assertThat(shapes).hasSize(ShapeCollector.MAX_SUBPATHS);

    long start = System.nanoTime();
    assertThatCode(() -> read(runs, shapes)).doesNotThrowAnyException();

    assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(5));
    assertThat(output.getAll()).isEmpty();
  }

  @Test
  void twentyThousandTallShapesAtRandomPlacesAreReadInUnderFiveSecondsQuietly(
      CapturedOutput output) {
    SplittableRandom random = new SplittableRandom(9);
    List<PageShape> shapes = new ArrayList<>();
    for (int i = 0; i < ShapeCollector.MAX_SUBPATHS; i++) {
      double x = random.nextDouble(0, 600);
      double y = random.nextDouble(0, 700);
      shapes.add(shape(x, y, x + random.nextDouble(0, 200), y + random.nextDouble(10, 300)));
    }
    List<TextRun> runs = new ArrayList<>();
    for (int i = 0; i < 5_000; i++) {
      runs.add(run(i / 5, "FAKE " + i, random.nextDouble(0, 600), random.nextDouble(0, 780)));
    }

    long start = System.nanoTime();
    assertThatCode(() -> read(runs, shapes)).doesNotThrowAnyException();

    assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(5));
    assertThat(output.getAll()).isEmpty();
  }

  /**
   * T-028b S2: work that reaches the row step and the emit step. 60 service rows, then every shape
   * left under the subpath cap is a thin bar across the medical-event column of the last row, and
   * every run left under 5,000 sits in one of the cells those bars make. The page is valid up to
   * the last row, where the medical-event column holds thousands of cells and the page falls back.
   */
  @Test
  void sixtyRowsWithThousandsOfCellsInTheLastRowAreReadInUnderFiveSecondsQuietly(
      CapturedOutput output) {
    long start = System.nanoTime();
    Optional<List<TableCell>> crowded = read(lastRowRuns(5_000), lastRowShapes());
    Optional<List<TableCell>> single =
        read(lastRowRuns(serviceRows(60).size() + 1), lastRowShapes());

    assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(5));
    assertThat(crowded).isEmpty();
    assertThat(single).isPresent();
    assertThat(single.get().getLast().row()).isEqualTo(60);
    assertThat(output.getAll()).isEmpty();
  }

  // Bars start at the top of the 60th service row and are 4 points apart, so each cell is 3.5 tall.
  private static final int BARS = ShapeCollector.MAX_SUBPATHS - 5 * 61 - 6;

  private static double lastRowTop() {
    return rowEdges(60)[60];
  }

  private static List<PageShape> lastRowShapes() {
    double[] rows = rowEdges(60);
    rows[61] = lastRowTop() + 4.0 * BARS + 4;
    List<PageShape> shapes = new ArrayList<>(table(FIVE, rows));
    for (int i = 0; i < BARS; i++) {
      double y = lastRowTop() + 4.0 * (i + 1);
      shapes.add(shape(FIVE[0], y - 0.25, FIVE[1], y + 0.25));
    }
    assertThat(shapes).hasSize(ShapeCollector.MAX_SUBPATHS);
    return shapes;
  }

  // The title and 60 service labels, then runs one per bar cell of the last row up to the count.
  private static List<TextRun> lastRowRuns(int count) {
    List<TextRun> runs = new ArrayList<>(serviceRows(60));
    for (int i = 0; runs.size() < count; i++) {
      double top = lastRowTop() + 4.0 * i + 0.75;
      runs.add(new TextRun(61 + i, "FAKE " + i, 35, top, 85, top + 2));
    }
    return runs;
  }

  private static Optional<List<TableCell>> read(List<TextRun> runs, List<PageShape> shapes) {
    return ServicesTableReader.read(runs, shapes, Tuning.DEFAULT);
  }

  // One title per column on one line: medical event, service, the networks, limitations.
  private static List<TextRun> titleRuns(double[] xs, int line, double top) {
    List<String> networks =
        List.of("Network Provider", "Out-of-Network Provider", "Third Network", "Fourth Network");
    List<String> titles = new ArrayList<>(List.of("Common Medical Event", "Services You May Need"));
    titles.addAll(networks.subList(0, xs.length - 4));
    titles.add("Limitations");
    List<TextRun> runs = new ArrayList<>();
    for (int c = 0; c < titles.size(); c++) {
      runs.add(run(line, titles.get(c), xs[c], top));
    }
    return runs;
  }

  // A title row 40 points tall, then rows 30 points tall.
  private static double[] rowEdges(int serviceRows) {
    double[] rows = new double[serviceRows + 2];
    rows[0] = 100;
    rows[1] = 140;
    for (int i = 2; i < rows.length; i++) {
      rows[i] = rows[i - 1] + 30;
    }
    return rows;
  }

  private static List<TextRun> serviceRows(int count) {
    List<TextRun> runs = new ArrayList<>(titleRuns(FIVE, 0, 115));
    double[] rows = rowEdges(count);
    for (int i = 1; i <= count; i++) {
      runs.add(run(i, "Service " + i, FIVE[1], rows[i] + 10));
    }
    return runs;
  }

  // A run 7 points tall, 5 points into its column, 4 points wide per character.
  private static TextRun run(int line, String text, double columnLeft, double top) {
    double x0 = columnLeft + 5;
    return new TextRun(line, text, x0, top, x0 + 4 * text.length(), top + 7);
  }

  private static PageShape shape(double x0, double y0, double x1, double y1) {
    return new PageShape((float) x0, (float) y0, (float) x1, (float) y1);
  }

  // One filled rectangle per cell, and a vertical border line down each boundary.
  private static List<PageShape> table(double[] xs, double[] ys) {
    List<PageShape> shapes = new ArrayList<>(grid(xs, ys));
    shapes.addAll(borders(xs, ys[0], ys[ys.length - 1]));
    return shapes;
  }

  private static List<PageShape> borders(double[] xs, double top, double bottom) {
    List<PageShape> lines = new ArrayList<>();
    for (double x : xs) {
      lines.add(shape(x - 0.25, top, x + 0.25, bottom));
    }
    return lines;
  }

  // One filled rectangle per cell.
  private static List<PageShape> grid(double[] xs, double[] ys) {
    List<PageShape> shapes = new ArrayList<>();
    for (int r = 0; r + 1 < ys.length; r++) {
      for (int c = 0; c + 1 < xs.length; c++) {
        shapes.add(shape(xs[c], ys[r], xs[c + 1], ys[r + 1]));
      }
    }
    return shapes;
  }

  private static List<PageShape> column(double[] xs, int col, double[] ys) {
    return grid(Arrays.copyOfRange(xs, col, col + 2), ys);
  }

  private static List<String> texts(List<TableCell> cells) {
    return cells.stream().map(cell -> cell.row() + " " + cell.col() + " " + cell.text()).toList();
  }
}
