package app.cairn.extract.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeout;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import java.awt.geom.Path2D;
import java.awt.geom.Point2D;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSInteger;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.LoggerFactory;

/**
 * T-028a criteria 2, 3 and 6: the shape collector boxes filled and stroked subpaths in the
 * displayed crop box and stops at its caps. Pages are built in memory with PDFBox; the image
 * placements are proven in a real child by {@link ImageStreamNotDecodedTest}.
 */
class ShapeCollectorTest {

  // Letter: 612 x 792 points, so y' = 792 - y.
  private final PDDocument document = new PDDocument();

  @AfterEach
  void close() throws IOException {
    document.close();
  }

  @Test
  void eachRectangleInOnePathIsItsOwnShape() {
    PDPage page = page("10 20 30 40 re 100 200 5 6 re 300 400 1 1 re f\n");

    ShapeResult result = ShapeCollector.collect(page);

    assertThat(result)
        .isEqualTo(
            new ShapeResult.Shapes(
                List.of(
                    new PageShape(10, 732, 40, 772),
                    new PageShape(100, 586, 105, 592),
                    new PageShape(300, 391, 301, 392))));
  }

  @Test
  void eachMoveToStartsANewSubpath() {
    PDPage page = page("10 10 m 20 10 l 20 30 l 50 50 m 60 55 l S\n");

    ShapeResult result = ShapeCollector.collect(page);

    assertThat(shapes(result))
        .containsExactly(new PageShape(10, 762, 20, 782), new PageShape(50, 737, 60, 742));
  }

  @Test
  void strokedAndFilledAndStrokedPathsAreAllShapes() {
    PDPage page = page("0 0 1 1 re S 2 2 1 1 re B 4 4 1 1 re b* 6 6 1 1 re f*\n");

    assertThat(shapes(ShapeCollector.collect(page))).hasSize(4);
  }

  @Test
  void aClipFollowedByEndPathEmitsNothing() {
    PDPage page = page("0 0 612 792 re W n\n");

    assertThat(ShapeCollector.collect(page)).isEqualTo(new ShapeResult.Shapes(List.of()));
  }

  @Test
  void aClipDiscardsTheCurrentPathSoALaterFillEmitsNothing() {
    PDPage page = page("0 0 10 10 re W f 20 20 5 5 re f\n");

    assertThat(shapes(ShapeCollector.collect(page)))
        .containsExactly(new PageShape(20, 767, 25, 772));
  }

  @Test
  void anEndedPathEmitsNothing() {
    PDPage page = page("0 0 10 10 re n\n");

    assertThat(shapes(ShapeCollector.collect(page))).isEmpty();
  }

  @Test
  void aCurveIsBoxedByItsControlPointsNotFlattened() {
    PDPage page = page("10 100 m 50 200 90 50 100 100 c S\n");

    assertThat(shapes(ShapeCollector.collect(page)))
        .containsExactly(new PageShape(10, 592, 100, 742));
  }

  @Test
  void theCurrentTransformationMatrixIsApplied() {
    PDPage page = page("q 2 0 0 2 10 10 cm 0 0 5 5 re f Q\n");

    assertThat(shapes(ShapeCollector.collect(page)))
        .containsExactly(new PageShape(10, 772, 20, 782));
  }

  @Test
  void coordinatesAreRoundedToTwoDecimals() {
    PDPage page = page("10.123 20.456 1 1 re f\n");

    assertThat(shapes(ShapeCollector.collect(page)))
        .containsExactly(new PageShape(10.12f, 770.54f, 11.12f, 771.54f));
  }

  @Test
  void coordinatesAreRelativeToANonZeroCropBoxAndClampedToIt() {
    PDPage page =
        page(
            PDRectangle.LETTER,
            new PDRectangle(100, 200, 300, 400),
            0,
            "150 250 50 50 re f 0 0 50 50 re f 350 550 500 500 re f\n");

    assertThat(shapes(ShapeCollector.collect(page)))
        .containsExactly(
            new PageShape(50, 300, 100, 350),
            new PageShape(0, 400, 0, 400),
            new PageShape(250, 0, 300, 50));
  }

  @ParameterizedTest
  @ValueSource(ints = {90, 180, 270})
  void aRotatedPageIsNotCollected(int rotation) {
    PDPage page = page(PDRectangle.LETTER, null, rotation, "0 0 10 10 re f\n");

    assertThat(ShapeCollector.collect(page)).isEqualTo(new ShapeResult.Rotated());
  }

  @Test
  void aSubpathWithAnInfiniteCoordinateIsSkipped() {
    // 1e38 times 10 overflows a float.
    PDPage page =
        page(
            "q 100000000000000000000000000000000000000.0 0 0 1 0 0 cm 0 0 10 10 re f Q"
                + " 5 5 10 10 re f\n");

    assertThat(shapes(ShapeCollector.collect(page)))
        .containsExactly(new PageShape(5, 777, 15, 787));
  }

  @Test
  void aSubpathWithANanCoordinateIsSkipped() {
    ShapeCollector collector = new ShapeCollector(page(""));

    ShapeResult result =
        collector.guarded(() -> {
          collector.moveTo(Float.NaN, 10);
          collector.lineTo(20, 20);
          collector.moveTo(30, 30);
          collector.lineTo(40, 40);
          collector.fillPath(Path2D.WIND_NON_ZERO);
        });

    assertThat(shapes(result)).containsExactly(new PageShape(30, 752, 40, 762));
  }

  @Test
  void capsAreTheCardsValues() {
    assertThat(ShapeCollector.MAX_SUBPATHS).isEqualTo(20_000);
    assertThat(ShapeCollector.MAX_POINTS).isEqualTo(200_000);
    assertThat(ShapeCollector.MAX_OPERATORS).isEqualTo(50_000);
  }

  @Test
  void theAllowedOperatorsAreExactlyThePathPaintingClippingStateAndFormOperators() {
    assertThat(ShapeCollector.ALLOWED_OPERATORS)
        .containsExactlyInAnyOrder(
            "m", "l", "c", "v", "y", "h", "re", "S", "s", "f", "F", "f*", "B", "B*", "b", "b*", "n",
            "W", "W*", "q", "Q", "cm", "Do");
  }

  @Test
  void theFormDrawCapIsOneThousand() {
    assertThat(ShapeCollector.MAX_FORM_DRAWS).isEqualTo(1_000);
  }

  @Test
  void exactly1000FormDrawsAreAllowed() {
    PDPage page = pageDrawing(form("0 0 1 1 re f\n"), 1_000);

    assertThat(shapes(ShapeCollector.collect(page))).hasSize(1_000);
  }

  @Test
  void formDraw1001IsTooMany() {
    PDPage page = pageDrawing(form("0 0 1 1 re f\n"), 1_001);

    assertThat(ShapeCollector.collect(page)).isEqualTo(new ShapeResult.TooMany());
  }

  // Operands without an operator never reach processOperator, so only the draw cap stops this.
  @Test
  void aFormOfOperandsOnlyDrawnManyTimesIsTooManyWithinThreeSeconds() {
    PDPage page = pageDrawing(form("1 ".repeat(10_000)), 5_000);

    ShapeResult result = assertTimeout(Duration.ofSeconds(3), () -> ShapeCollector.collect(page));

    assertThat(result).isEqualTo(new ShapeResult.TooMany());
  }

  @Test
  void aDoWhoseSubtypeIsAStringOrNotAFormDrawsNothing() {
    COSStream stringForm = form("0 0 1 1 re f\n");
    stringForm.setString(COSName.SUBTYPE, "Form");
    COSStream postScript = form("0 0 1 1 re f\n");
    postScript.setItem(COSName.SUBTYPE, COSName.PS);
    COSDictionary forms = new COSDictionary();
    forms.setItem(COSName.getPDFName("S"), stringForm);
    forms.setItem(COSName.getPDFName("P"), postScript);
    PDPage page = page("/S Do /P Do /Missing Do 5 5 1 1 re f\n");
    page.getResources().getCOSObject().setItem(COSName.XOBJECT, forms);

    assertThat(shapes(ShapeCollector.collect(page))).containsExactly(new PageShape(5, 786, 6, 787));
  }

  @Test
  void aSubpathOfOnePointIsNotAShape() {
    PDPage page = page("10 10 m 50 50 m 60 60 l S\n");

    assertThat(shapes(ShapeCollector.collect(page)))
        .containsExactly(new PageShape(50, 732, 60, 742));
  }

  @Test
  void singlePointSubpathsCountTowardTheSubpathCap() {
    PDPage page = page("10 10 m\n".repeat(20_001) + "S\n");

    assertThat(ShapeCollector.collect(page)).isEqualTo(new ShapeResult.TooMany());
  }

  @Test
  void skippedSubpathsCountTowardTheSubpathCap() {
    ShapeCollector collector = new ShapeCollector(page(""));

    ShapeResult result =
        collector.guarded(() -> {
          for (int i = 0; i < 20_001; i++) {
            collector.moveTo(Float.NaN, 0);
          }
        });

    assertThat(result).isEqualTo(new ShapeResult.TooMany());
  }

  @Test
  void twentyThousandThinRectanglesAreShapes() {
    PDPage page = page("0 0 0.1 1 re\n".repeat(20_000) + "f\n");

    assertThat(shapes(ShapeCollector.collect(page))).hasSize(20_000);
  }

  @Test
  void twentyThousandAndOneRectanglesAreTooMany() {
    PDPage page = page("0 0 0.1 1 re\n".repeat(20_001) + "f\n");

    assertThat(ShapeCollector.collect(page)).isEqualTo(new ShapeResult.TooMany());
  }

  // Through page content the operator cap (50,000) trips long before the point cap (200,000).
  @Test
  void onePathOf200001LineTosTripsTheOperatorCap() {
    PDPage page = page("0 0 m\n" + "1 1 l\n".repeat(200_001) + "S\n");

    assertThat(ShapeCollector.collect(page)).isEqualTo(new ShapeResult.TooMany());
  }

  @Test
  void exactly200000PointsAreAllowedThroughTheCallbacks() {
    ShapeCollector collector = new ShapeCollector(page(""));

    ShapeResult result =
        collector.guarded(() -> {
          collector.moveTo(0, 0);
          for (int i = 0; i < 199_999; i++) {
            collector.lineTo(1, 1);
          }
          collector.strokePath();
        });

    assertThat(shapes(result)).hasSize(1);
  }

  // The point cap is reachable only through the callbacks; page content trips the operator cap.
  @Test
  void point200001IsTooManyThroughTheCallbacks() {
    ShapeCollector collector = new ShapeCollector(page(""));

    ShapeResult result =
        collector.guarded(() -> {
          collector.moveTo(0, 0);
          for (int i = 0; i < 200_000; i++) {
            collector.lineTo(1, 1);
          }
        });

    assertThat(result).isEqualTo(new ShapeResult.TooMany());
  }

  @Test
  void exactly50000OperatorsAreAllowed() {
    PDPage page = page("q Q\n".repeat(25_000));

    assertThat(ShapeCollector.collect(page)).isEqualTo(new ShapeResult.Shapes(List.of()));
  }

  @Test
  void operator50001IsTooMany() {
    PDPage page = page("q Q\n".repeat(25_000) + "n\n");

    assertThat(ShapeCollector.collect(page)).isEqualTo(new ShapeResult.TooMany());
  }

  @Test
  void operatorsTheCollectorIgnoresStillCount() {
    PDPage page = page("BT ET\n".repeat(25_000) + "n\n");

    assertThat(ShapeCollector.collect(page)).isEqualTo(new ShapeResult.TooMany());
  }

  @Test
  void aFormThatCallsItselfThroughSeveralChildrenStopsAtTheOperatorCapWithinOneSecond() {
    PDPage page = selfCallingForm();

    ShapeResult result = assertTimeout(Duration.ofSeconds(1), () -> ShapeCollector.collect(page));

    assertThat(result).isEqualTo(new ShapeResult.TooMany());
  }

  @Test
  void shapesInsideAFormAreCollectedInPageSpace() {
    COSStream form = form("0 0 10 10 re f\n");
    resources(form, new COSDictionary());
    PDPage page = page("q 1 0 0 1 100 100 cm /F Do Q\n");
    COSDictionary forms = new COSDictionary();
    forms.setItem(COSName.getPDFName("F"), form);
    page.getResources().getCOSObject().setItem(COSName.XOBJECT, forms);

    assertThat(shapes(ShapeCollector.collect(page)))
        .containsExactly(new PageShape(100, 682, 110, 692));
  }

  @Test
  void anImageXObjectAndAnInlineImageAreSkipped() {
    COSStream image = stream("not image data");
    image.setItem(COSName.TYPE, COSName.XOBJECT);
    image.setItem(COSName.SUBTYPE, COSName.IMAGE);
    image.setInt(COSName.WIDTH, 1);
    image.setInt(COSName.HEIGHT, 1);
    image.setItem(COSName.FILTER, COSName.FLATE_DECODE);
    PDPage page =
        page(
            "q 10 0 0 10 0 0 cm /Im1 Do Q\n"
                + "q BI /W 1 /H 1 /BPC 8 /CS /G /F /Fl ID\nxx\nEI\nQ\n"
                + "/Sh1 sh 1 1 1 rg 0 0 1 1 re f\n");
    COSDictionary images = new COSDictionary();
    images.setItem(COSName.getPDFName("Im1"), image);
    page.getResources().getCOSObject().setItem(COSName.XOBJECT, images);

    assertThat(shapes(ShapeCollector.collect(page))).containsExactly(new PageShape(0, 791, 1, 792));
  }

  @Test
  void aSegmentWithoutACurrentPointStartsThePathAtItsEndPoint() {
    PDPage page = page("h 10 10 l 20 20 l S 0 0 5 5 30 30 c 40 40 l S\n");

    assertThat(shapes(ShapeCollector.collect(page)))
        .containsExactly(new PageShape(10, 772, 20, 782), new PageShape(30, 752, 40, 762));
  }

  @Test
  void hostilePagesLogNothing() {
    PDPage selfCalling = selfCallingForm();
    PDPage noMoveTo = page("h 10 10 l n 0 0 5 5 30 30 c n 1 1 2 2 v n 1 1 2 2 y S\n");
    PDPage broken = page("Q Q\n");
    ListAppender<ILoggingEvent> logs = new ListAppender<>();
    Logger root = (Logger) LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME);
    logs.start();
    root.addAppender(logs);
    try {
      ShapeCollector.collect(selfCalling);
      ShapeCollector.collect(noMoveTo);
      ShapeCollector.collect(broken);
    } finally {
      root.detachAppender(logs);
    }

    assertThat(logs.list).isEmpty();
  }

  @Test
  void aPdfboxFailureIsFailedAndCarriesNothing() {
    PDPage page = page("Q 0 0 1 1 re f\n");

    ShapeResult result = ShapeCollector.collect(page);

    assertThat(result).isEqualTo(new ShapeResult.Failed());
    assertThat(result.toString()).isEqualTo("Failed[]");
  }

  @Test
  void aPageWithNoContentHasNoShapes() {
    PDPage page = new PDPage(PDRectangle.LETTER);

    assertThat(ShapeCollector.collect(page)).isEqualTo(new ShapeResult.Shapes(List.of()));
  }

  @Test
  void theCurrentPointFollowsThePath() {
    ShapeCollector collector = new ShapeCollector(page(""));

    ShapeResult result =
        collector.guarded(() -> {
          assertThat(collector.getCurrentPoint()).isNull();
          collector.moveTo(1, 2);
          collector.curveTo(3, 4, 5, 6, 7, 8);
          assertThat(collector.getCurrentPoint()).isEqualTo(new Point2D.Float(7, 8));
          collector.closePath();
          assertThat(collector.getCurrentPoint()).isEqualTo(new Point2D.Float(1, 2));
          collector.strokePath();
          assertThat(collector.getCurrentPoint()).isNull();
        });

    assertThat(shapes(result)).containsExactly(new PageShape(1, 784, 7, 790));
  }

  private static List<PageShape> shapes(ShapeResult result) {
    assertThat(result).isInstanceOf(ShapeResult.Shapes.class);
    return ((ShapeResult.Shapes) result).shapes();
  }

  // A form that draws three children, each of which draws the form twice. It draws no path, so
  // only the operator cap can stop it.
  private PDPage selfCallingForm() {
    COSStream parent = form("/C1 Do /C2 Do /C3 Do\n");
    COSDictionary parentForms = new COSDictionary();
    for (String name : new String[] {"C1", "C2", "C3"}) {
      COSStream child = form("/P Do /P Do\n");
      COSDictionary childForms = new COSDictionary();
      childForms.setItem(COSName.getPDFName("P"), parent);
      resources(child, childForms);
      parentForms.setItem(COSName.getPDFName(name), child);
    }
    resources(parent, parentForms);
    PDPage page = page("/P Do\n");
    COSDictionary pageForms = new COSDictionary();
    pageForms.setItem(COSName.getPDFName("P"), parent);
    page.getResources().getCOSObject().setItem(COSName.XOBJECT, pageForms);
    return page;
  }

  private PDPage page(String content) {
    return page(PDRectangle.LETTER, null, 0, content);
  }

  private PDPage page(PDRectangle media, PDRectangle crop, int rotation, String content) {
    PDPage page = new PDPage(media);
    if (crop != null) {
      page.setCropBox(crop);
    }
    page.setRotation(rotation);
    page.setResources(new PDResources());
    page.getCOSObject().setItem(COSName.CONTENTS, stream(content));
    return page;
  }

  // A page that draws the form the given number of times.
  private PDPage pageDrawing(COSStream form, int draws) {
    PDPage page = page("/F Do\n".repeat(draws));
    COSDictionary forms = new COSDictionary();
    forms.setItem(COSName.getPDFName("F"), form);
    page.getResources().getCOSObject().setItem(COSName.XOBJECT, forms);
    return page;
  }

  private COSStream form(String content) {
    COSStream form = stream(content);
    form.setItem(COSName.TYPE, COSName.XOBJECT);
    form.setItem(COSName.SUBTYPE, COSName.FORM);
    COSArray box = new COSArray();
    box.add(COSInteger.get(0));
    box.add(COSInteger.get(0));
    box.add(COSInteger.get(612));
    box.add(COSInteger.get(792));
    form.setItem(COSName.BBOX, box);
    return form;
  }

  private static void resources(COSStream form, COSDictionary xobjects) {
    COSDictionary resources = new COSDictionary();
    resources.setItem(COSName.XOBJECT, xobjects);
    form.setItem(COSName.RESOURCES, resources);
  }

  private COSStream stream(String content) {
    COSStream stream = document.getDocument().createCOSStream();
    try (OutputStream out = stream.createRawOutputStream()) {
      out.write(content.getBytes(StandardCharsets.US_ASCII));
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
    return stream;
  }
}
