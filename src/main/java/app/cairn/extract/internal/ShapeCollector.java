package app.cairn.extract.internal;

import java.awt.geom.Point2D;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.apache.pdfbox.contentstream.PDFGraphicsStreamEngine;
import org.apache.pdfbox.contentstream.operator.Operator;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSNumber;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.graphics.image.PDImage;

/**
 * Collects the bounding box of every filled or stroked subpath on one page. The second and last
 * PDFBox stream engine the extraction child runs (ChildDoesNotRenderTest): it never renders.
 *
 * <p>Only path and painting operators, clipping, the graphics-state stack and matrix ({@code q},
 * {@code Q}, {@code cm}) and form {@code Do} reach PDFBox; every other operator is counted and
 * dropped before PDFBox reads it, so image XObjects, inline images, shadings, color spaces, fonts
 * and text are never loaded or decoded. Text-showing operators are dropped too, so Type3 glyph
 * outlines are never collected. {@code Do} reaches PDFBox only for a stream whose {@code /Subtype}
 * is the name {@code /Form}.
 *
 * <p>Work is capped per page: subpaths and points bound memory, the operator cap (form contents
 * included) bounds operator-heavy content, and the form-draw cap bounds how often forms are
 * re-parsed. The cost of one draw still grows with the form's size, so the child's time limit is
 * the final bound. Any failure is a result, never an exception. Nothing is logged, and no result
 * carries document text.
 */
final class ShapeCollector extends PDFGraphicsStreamEngine {

  static final int MAX_SUBPATHS = 20_000;

  // Defense in depth: through page content the operator cap trips first (at most 4 points per
  // operator, and a rectangle also counts as a subpath).
  static final int MAX_POINTS = 200_000;

  static final int MAX_OPERATORS = 50_000;

  // Each draw re-parses the form, so this bounds content that has few operators, such as operands
  // with no operator.
  static final int MAX_FORM_DRAWS = 1_000;

  // Path construction, painting, clipping, the graphics state stack, the CTM, and Do.
  static final Set<String> ALLOWED_OPERATORS =
      Set.of(
          "m", "l", "c", "v", "y", "h", "re", "S", "s", "f", "F", "f*", "B", "B*", "b", "b*", "n",
          "W", "W*", "q", "Q", "cm", "Do");

  // Operand counts of the segment operators, whose last two operands are the end point.
  private static final Map<String, Integer> SEGMENT_OPERANDS =
      Map.of("l", 2, "c", 6, "v", 4, "y", 4);

  // PDFBox skips a form nested deeper than this, but logs; this skips it first.
  private static final int MAX_FORM_DEPTH = 50;

  private final float left;
  private final float top;
  private final float width;
  private final float height;
  private final List<PageShape> shapes = new ArrayList<>();
  // Finished subpaths of the current path, each {x0, y0, x1, y1, point count} in user space; x0
  // is NaN when the subpath had a non-finite point. Those and single-point subpaths are skipped.
  private final List<float[]> path = new ArrayList<>();
  private float[] subpath;
  private Point2D.Float start;
  private Point2D.Float current;
  private int subpaths;
  private int points;
  private int operators;
  private int formDraws;

  ShapeCollector(PDPage page) {
    super(page);
    PDRectangle crop = page.getCropBox();
    left = crop.getLowerLeftX();
    top = crop.getUpperRightY();
    width = crop.getWidth();
    height = crop.getHeight();
  }

  /** The shapes of one page, or why there are none. Never throws. */
  static ShapeResult collect(PDPage page) {
    try {
      if (page.getRotation() != 0) {
        return new ShapeResult.Rotated();
      }
      ShapeCollector collector = new ShapeCollector(page);
      return collector.guarded(() -> collector.processPage(page));
    } catch (RuntimeException | StackOverflowError e) {
      return new ShapeResult.Failed();
    }
  }

  /** Work that may call this collector's callbacks. */
  interface Work {
    void run() throws IOException;
  }

  /** Runs the work and maps a cap or any failure to a result. Package-private for tests. */
  ShapeResult guarded(Work work) {
    try {
      work.run();
      return new ShapeResult.Shapes(shapes);
    } catch (Stop e) {
      return new ShapeResult.TooMany();
    } catch (IOException | RuntimeException | StackOverflowError e) {
      return new ShapeResult.Failed();
    }
  }

  @Override
  protected void processOperator(Operator operator, List<COSBase> operands) throws IOException {
    if (++operators > MAX_OPERATORS) {
      throw new Stop();
    }
    String name = operator.getName();
    if (!ALLOWED_OPERATORS.contains(name)
        || ("Do".equals(name) && (getLevel() >= MAX_FORM_DEPTH || !namesAForm(operands)))
        || ("h".equals(name) && current == null)) {
      return;
    }
    if ("Do".equals(name) && ++formDraws > MAX_FORM_DRAWS) {
      throw new Stop();
    }
    if (current == null && SEGMENT_OPERANDS.containsKey(name)) {
      // PDFBox would log, then move to the segment's end point; this does the same, unlogged.
      int count = SEGMENT_OPERANDS.get(name);
      if (operands.size() >= count
          && operands.subList(0, count).stream().allMatch(COSNumber.class::isInstance)) {
        Point2D.Float end =
            transformedPoint(
                ((COSNumber) operands.get(count - 2)).floatValue(),
                ((COSNumber) operands.get(count - 1)).floatValue());
        moveTo(end.x, end.y);
        return;
      }
    }
    super.processOperator(operator, operands);
  }

  // Whether Do names a form: a stream whose /Subtype is the name /Form, read from its dictionary
  // without loading it. Images, PostScript, a string /Subtype and missing names are skipped.
  private boolean namesAForm(List<COSBase> operands) {
    PDResources resources = getResources();
    if (operands.isEmpty() || !(operands.getFirst() instanceof COSName name) || resources == null) {
      return false;
    }
    COSDictionary xobjects = resources.getCOSObject().getCOSDictionary(COSName.XOBJECT);
    return xobjects != null
        && xobjects.getDictionaryObject(name) instanceof COSStream stream
        && COSName.FORM.equals(stream.getDictionaryObject(COSName.SUBTYPE));
  }

  // PDFBox would log some operator failures and go on; here each one fails the page, unlogged.
  @Override
  protected void operatorException(Operator operator, List<COSBase> operands, IOException e)
      throws IOException {
    throw e;
  }

  @Override
  public void appendRectangle(Point2D p0, Point2D p1, Point2D p2, Point2D p3) {
    endSubpath();
    startSubpath();
    add((float) p0.getX(), (float) p0.getY());
    add((float) p1.getX(), (float) p1.getY());
    add((float) p2.getX(), (float) p2.getY());
    add((float) p3.getX(), (float) p3.getY());
    endSubpath();
    // The rectangle is its own closed subpath; the current point is its first corner.
    start = new Point2D.Float((float) p0.getX(), (float) p0.getY());
    current = start;
  }

  @Override
  public void moveTo(float x, float y) {
    endSubpath();
    startSubpath();
    add(x, y);
    start = new Point2D.Float(x, y);
    current = start;
  }

  @Override
  public void lineTo(float x, float y) {
    continueSubpath();
    add(x, y);
    current = new Point2D.Float(x, y);
  }

  @Override
  public void curveTo(float x1, float y1, float x2, float y2, float x3, float y3) {
    continueSubpath();
    add(x1, y1);
    add(x2, y2);
    add(x3, y3);
    current = new Point2D.Float(x3, y3);
  }

  @Override
  public Point2D getCurrentPoint() {
    return current;
  }

  @Override
  public void closePath() {
    current = start;
  }

  @Override
  public void endPath() {
    discard();
  }

  @Override
  public void clip(int windingRule) {
    discard();
  }

  @Override
  public void strokePath() {
    paint();
  }

  @Override
  public void fillPath(int windingRule) {
    paint();
  }

  @Override
  public void fillAndStrokePath(int windingRule) {
    paint();
  }

  @Override
  public void drawImage(PDImage image) {
    // Images never reach this engine, and the image is never touched.
  }

  @Override
  public void shadingFill(COSName shadingName) {
    // Shadings never reach this engine, and the shading is never touched.
  }

  // After a rectangle, a line or curve starts a new subpath at the current point.
  private void continueSubpath() {
    if (subpath == null) {
      startSubpath();
      if (current != null) {
        add(current.x, current.y);
      }
    }
  }

  private void startSubpath() {
    if (++subpaths > MAX_SUBPATHS) {
      throw new Stop();
    }
    subpath = new float[] {Float.MAX_VALUE, Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE, 0};
  }

  private void add(float x, float y) {
    if (++points > MAX_POINTS) {
      throw new Stop();
    }
    subpath[4]++;
    if (!Float.isFinite(x) || !Float.isFinite(y)) {
      subpath[0] = Float.NaN;
      return;
    }
    subpath[0] = Math.min(subpath[0], x);
    subpath[1] = Math.min(subpath[1], y);
    subpath[2] = Math.max(subpath[2], x);
    subpath[3] = Math.max(subpath[3], y);
  }

  private void endSubpath() {
    if (subpath != null) {
      path.add(subpath);
      subpath = null;
    }
  }

  private void paint() {
    endSubpath();
    for (float[] box : path) {
      if (!Float.isNaN(box[0]) && box[4] > 1) {
        // y flips, so the larger user-space y is the box's top on the displayed page.
        shapes.add(
            new PageShape(
                fit(box[0] - left, width),
                fit(top - box[3], height),
                fit(box[2] - left, width),
                fit(top - box[1], height)));
      }
    }
    discard();
  }

  private void discard() {
    path.clear();
    subpath = null;
    start = null;
    current = null;
  }

  // Clamped to the crop box, then rounded to 2 decimals, as TextLineStripper does.
  private static float fit(double value, double max) {
    return (float) (Math.round(Math.clamp(value, 0, max) * 100) / 100.0);
  }

  /** Thrown from a callback at a cap and caught in {@link #guarded}; carries nothing. */
  private static final class Stop extends RuntimeException {
    private static final long serialVersionUID = 1L;

    Stop() {
      super(null, null, false, false);
    }
  }
}
