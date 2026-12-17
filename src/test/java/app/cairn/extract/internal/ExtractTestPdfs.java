package app.cairn.extract.internal;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.zip.Deflater;
import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSFloat;
import org.apache.pdfbox.cos.COSInteger;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDDocumentInformation;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.common.PDStream;
import org.apache.pdfbox.pdmodel.encryption.AccessPermission;
import org.apache.pdfbox.pdmodel.encryption.StandardProtectionPolicy;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;

/**
 * Synthetic PDFs for the text extractor, built in memory with PDFBox. Every page uses one font,
 * {@code /F1}: Helvetica with WinAnsi encoding, where codes 1 and 2 are remapped to U+0001 and
 * U+0085 so a test can put C0 and C1 control characters into extracted text.
 */
final class ExtractTestPdfs {

  /** Helvetica's font box is 1,156 units tall; PDFBox takes half of it as the glyph height. */
  static final double GLYPH_HEIGHT_PER_POINT = 0.578;

  private ExtractTestPdfs() {}

  /** Text drawn at a baseline position in unrotated user space, in a font size. */
  record Text(double x, double y, double size, String content) {}

  /** One page: its media box, optional crop box, rotation, and text runs. */
  record Page(PDRectangle mediaBox, PDRectangle cropBox, int rotation, List<Text> texts) {

    static Page letter(Text... texts) {
      return new Page(PDRectangle.LETTER, null, 0, List.of(texts));
    }
  }

  /**
   * Two lines the section locator counts as 2 of the 3 required SBC headings, so the child prints
   * the cells of a synthetic PDF instead of refusing it as {@code not_an_sbc}.
   */
  static final List<String> HEADINGS =
      List.of("Important Questions FAKE", "About these Coverage Examples: FAKE");

  /** A page with the {@link #HEADINGS}, one per line, to put after the pages a test is about. */
  static Page headingsPage() {
    return Page.letter(
        new Text(72, 700, 12, HEADINGS.get(0)), new Text(72, 650, 12, HEADINGS.get(1)));
  }

  /** The width of a WinAnsi string in Helvetica, in points. */
  static double width(String content, double size) {
    try {
      return new PDType1Font(Standard14Fonts.FontName.HELVETICA).getStringWidth(content)
          / 1000
          * size;
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  static byte[] pdf(Page... pages) {
    try (PDDocument document = document()) {
      for (Page page : pages) {
        document.addPage(page(document, page));
      }
      return save(document);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  /** A filled rectangle in unrotated user space: lower-left corner, width and height. */
  record Rect(double x, double y, double width, double height) {}

  /** Like {@link #pdf}, with filled rectangles drawn on the first page after its text. */
  static byte[] pdfWithRectangles(List<Rect> rectangles, Page first, Page... rest) {
    try (PDDocument document = document()) {
      PDPage page = page(document, first);
      StringBuilder drawing = new StringBuilder();
      for (Rect rect : rectangles) {
        drawing
            .append(rect.x())
            .append(' ')
            .append(rect.y())
            .append(' ')
            .append(rect.width())
            .append(' ')
            .append(rect.height())
            .append(" re f\n");
      }
      appendContent(document, page, drawing.toString());
      document.addPage(page);
      for (Page more : rest) {
        document.addPage(page(document, more));
      }
      return save(document);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  /** Pages that each carry one line of {@code perPage} letters. */
  static byte[] lettersPerPage(int... perPage) {
    Page[] pages = new Page[perPage.length];
    for (int i = 0; i < perPage.length; i++) {
      pages[i] =
          perPage[i] == 0
              ? Page.letter()
              : Page.letter(new Text(20, 700, 8, "A".repeat(perPage[i])));
    }
    return pdf(pages);
  }

  /** The given number of pages, each with a line of 60 letters. */
  static byte[] textPages(int pages) {
    int[] perPage = new int[pages];
    Arrays.fill(perPage, 60);
    return lettersPerPage(perPage);
  }

  static byte[] encryptedWithUserPassword() {
    try (PDDocument document = document()) {
      document.addPage(page(document, Page.letter(new Text(20, 700, 8, "A".repeat(60)))));
      StandardProtectionPolicy policy =
          new StandardProtectionPolicy(
              "synthetic-owner-password", "synthetic-user-password", new AccessPermission());
      policy.setEncryptionKeyLength(256);
      document.protect(policy);
      return save(document);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  /** Where a page carries a huge image that only a decoder would expand. */
  enum Placement {
    FLATE_XOBJECT,
    INLINE_FLATE,
    IN_FORM_XOBJECT,
    IN_TYPE3_GLYPH,
    JPX,
    JBIG2_WITH_GLOBALS,
    DCT_HUGE_FRAME,
    SOFT_MASK,
    TILING_PATTERN,
    STRING_SUBTYPE
  }

  /** {@link #imageBomb} with a Flate image XObject named {@code Im1} in the page resources. */
  static byte[] hugeImageWithTextLine(String line) {
    return imageBomb(Placement.FLATE_XOBJECT, line);
  }

  /**
   * One page with a text line and a huge image in the given placement: 20,000 x 20,000 RGB pixels
   * (1.2 GB decoded) as two nested Flate layers of zeros, or a JPX, JBIG2 or DCT stream whose
   * header claims a huge size, then a {@link #headingsPage}. Every file stays small.
   */
  static byte[] imageBomb(Placement placement, String line) {
    try (PDDocument document = document()) {
      PDPage page = page(document, Page.letter(new Text(20, 700, 10, line)));
      COSDictionary resources = page.getResources().getCOSObject();
      switch (placement) {
        case FLATE_XOBJECT -> drawImage(document, page, resources, flateImage(document));
        case INLINE_FLATE -> appendContent(document, page, inlineImage());
        case IN_FORM_XOBJECT -> {
          COSStream form = drawingStream(document, flateImage(document));
          form.setItem(COSName.TYPE, COSName.XOBJECT);
          form.setItem(COSName.SUBTYPE, COSName.FORM);
          resources.setItem(COSName.XOBJECT, named("Fm1", form));
          appendContent(document, page, "q /Fm1 Do Q\n");
        }
        case IN_TYPE3_GLYPH -> {
          resources.setItem(COSName.FONT, type3Fonts(document, flateImage(document)));
          appendContent(document, page, "BT /F1 1 Tf 12 0 0 12 20 600 Tm /T3 12 Tf (AAAA) Tj ET\n");
        }
        case JPX ->
            drawImage(document, page, resources, encodedImage(document, "JPXDecode", jpx()));
        case JBIG2_WITH_GLOBALS -> {
          COSStream image = encodedImage(document, "JBIG2Decode", jbig2Page());
          image.setItem(COSName.COLORSPACE, COSName.DEVICEGRAY);
          image.setInt(COSName.BITS_PER_COMPONENT, 1);
          COSStream globals = rawStream(document, jbig2Globals());
          COSDictionary parameters = new COSDictionary();
          parameters.setItem(COSName.JBIG2_GLOBALS, globals);
          image.setItem(COSName.DECODE_PARMS, parameters);
          drawImage(document, page, resources, image);
        }
        case DCT_HUGE_FRAME ->
            drawImage(document, page, resources, encodedImage(document, "DCTDecode", dct()));
        case SOFT_MASK -> {
          COSStream image = flateImage(document);
          COSStream mask = flateImage(document);
          mask.setItem(COSName.COLORSPACE, COSName.DEVICEGRAY);
          image.setItem(COSName.SMASK, mask);
          drawImage(document, page, resources, image);
        }
        case TILING_PATTERN -> {
          COSStream pattern = drawingStream(document, flateImage(document));
          pattern.setItem(COSName.TYPE, COSName.PATTERN);
          pattern.setInt(COSName.PATTERN_TYPE, 1);
          pattern.setInt(COSName.PAINT_TYPE, 1);
          pattern.setInt(COSName.TILING_TYPE, 1);
          pattern.setInt(COSName.X_STEP, 100);
          pattern.setInt(COSName.Y_STEP, 100);
          resources.setItem(COSName.PATTERN, named("P1", pattern));
          appendContent(document, page, "q /Pattern cs /P1 scn 0 0 612 500 re f Q\n");
        }
        case STRING_SUBTYPE -> {
          // /Subtype as a string, not a name, so a check that compares names misses it.
          COSStream image = flateImage(document);
          image.setString(COSName.SUBTYPE, "Image");
          drawImage(document, page, resources, image);
        }
      }
      document.addPage(page);
      document.addPage(page(document, headingsPage()));
      return save(document);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  private static void drawImage(
      PDDocument document, PDPage page, COSDictionary resources, COSStream image)
      throws IOException {
    resources.setItem(COSName.XOBJECT, named("Im1", image));
    appendContent(document, page, "q 100 0 0 100 300 300 cm /Im1 Do Q\n");
  }

  // A stream with a bounding box and resources whose content draws the image.
  private static COSStream drawingStream(PDDocument document, COSStream image) throws IOException {
    COSStream stream =
        rawStream(document, "q 100 0 0 100 0 0 cm /Im1 Do Q\n".getBytes(StandardCharsets.US_ASCII));
    stream.setItem(COSName.BBOX, box(100));
    COSDictionary resources = new COSDictionary();
    resources.setItem(COSName.XOBJECT, named("Im1", image));
    stream.setItem(COSName.RESOURCES, resources);
    return stream;
  }

  // The page's Helvetica plus a Type3 font whose one glyph draws the image.
  private static COSDictionary type3Fonts(PDDocument document, COSStream image) throws IOException {
    COSStream glyph =
        rawStream(
            document,
            "1000 0 d0 q 1000 0 0 1000 0 0 cm /Im1 Do Q\n".getBytes(StandardCharsets.US_ASCII));
    COSDictionary procs = named("g", glyph);
    COSDictionary encoding = new COSDictionary();
    encoding.setItem(COSName.TYPE, COSName.ENCODING);
    COSArray differences = new COSArray();
    differences.add(COSInteger.get(65));
    differences.add(COSName.getPDFName("g"));
    encoding.setItem(COSName.DIFFERENCES, differences);
    COSDictionary glyphResources = new COSDictionary();
    glyphResources.setItem(COSName.XOBJECT, named("Im1", image));
    COSArray matrix = new COSArray();
    for (float value : new float[] {0.001f, 0, 0, 0.001f, 0, 0}) {
      matrix.add(new COSFloat(value));
    }
    COSArray widths = new COSArray();
    widths.add(COSInteger.get(1000));
    COSDictionary font = new COSDictionary();
    font.setItem(COSName.TYPE, COSName.FONT);
    font.setItem(COSName.SUBTYPE, COSName.TYPE3);
    font.setItem(COSName.FONT_BBOX, box(1000));
    font.setItem(COSName.FONT_MATRIX, matrix);
    font.setItem(COSName.CHAR_PROCS, procs);
    font.setItem(COSName.ENCODING, encoding);
    font.setInt(COSName.FIRST_CHAR, 65);
    font.setInt(COSName.LAST_CHAR, 65);
    font.setItem(COSName.WIDTHS, widths);
    font.setItem(COSName.RESOURCES, glyphResources);
    COSDictionary fonts = new COSDictionary();
    fonts.setItem(COSName.getPDFName("F1"), font());
    fonts.setItem(COSName.getPDFName("T3"), font);
    return fonts;
  }

  private static COSStream flateImage(PDDocument document) throws IOException {
    COSStream image = imageDictionary(document);
    COSArray filters = new COSArray();
    filters.add(COSName.FLATE_DECODE);
    filters.add(COSName.FLATE_DECODE);
    image.setItem(COSName.FILTER, filters);
    try (OutputStream out = image.createRawOutputStream()) {
      out.write(deflate(zerosDeflated(20_000L * 20_000 * 3)));
    }
    return image;
  }

  private static COSStream encodedImage(PDDocument document, String filter, byte[] data)
      throws IOException {
    COSStream image = imageDictionary(document);
    image.setItem(COSName.FILTER, COSName.getPDFName(filter));
    try (OutputStream out = image.createRawOutputStream()) {
      out.write(data);
    }
    return image;
  }

  private static COSStream imageDictionary(PDDocument document) {
    COSStream image = document.getDocument().createCOSStream();
    image.setItem(COSName.TYPE, COSName.XOBJECT);
    image.setItem(COSName.SUBTYPE, COSName.IMAGE);
    image.setInt(COSName.WIDTH, 20_000);
    image.setInt(COSName.HEIGHT, 20_000);
    image.setInt(COSName.BITS_PER_COMPONENT, 8);
    image.setItem(COSName.COLORSPACE, COSName.DEVICERGB);
    return image;
  }

  private static COSStream rawStream(PDDocument document, byte[] data) throws IOException {
    COSStream stream = document.getDocument().createCOSStream();
    try (OutputStream out = stream.createRawOutputStream()) {
      out.write(data);
    }
    return stream;
  }

  // ASCIIHex on top of the two Flate layers, so the data can never contain "EI".
  private static String inlineImage() {
    byte[] data = deflate(zerosDeflated(20_000L * 20_000 * 3));
    StringBuilder hex = new StringBuilder(data.length * 2 + 1);
    for (byte value : data) {
      hex.append(String.format("%02X", value & 0xFF));
    }
    hex.append('>');
    return "q 100 0 0 100 300 300 cm\nBI /W 20000 /H 20000 /BPC 8 /CS /RGB /F [/AHx /Fl /Fl]\nID\n"
        + hex
        + "\nEI\nQ\n";
  }

  // A JPEG 2000 codestream start: SOC, then SIZ claiming 60,000 x 60,000 pixels in 3 components.
  private static byte[] jpx() {
    return bytes(
        0xFF, 0x4F, 0xFF, 0x51, 0x00, 0x2F, 0x00, 0x00, 0x00, 0x00, 0xEA, 0x60, 0x00, 0x00, 0xEA,
        0x60, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0xEA, 0x60, 0x00, 0x00,
        0xEA, 0x60, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x03, 0x07, 0x01, 0x01,
        0x07, 0x01, 0x01, 0x07, 0x01, 0x01, 0xFF, 0xD9);
  }

  // A JBIG2 page information segment claiming a 60,000 x 60,000 page.
  private static byte[] jbig2Page() {
    return bytes(
        0x00, 0x00, 0x00, 0x01, 0x30, 0x00, 0x01, 0x00, 0x00, 0x00, 0x13, 0x00, 0x00, 0xEA, 0x60,
        0x00, 0x00, 0xEA, 0x60, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00);
  }

  // A JBIG2 end-of-file segment as the globals stream.
  private static byte[] jbig2Globals() {
    return bytes(0x00, 0x00, 0x00, 0x00, 0x33, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00);
  }

  // A baseline JPEG header whose frame claims 65,535 x 65,535 pixels, then end of image.
  private static byte[] dct() {
    return bytes(
        0xFF, 0xD8, 0xFF, 0xC0, 0x00, 0x11, 0x08, 0xFF, 0xFF, 0xFF, 0xFF, 0x03, 0x01, 0x11, 0x00,
        0x02, 0x11, 0x00, 0x03, 0x11, 0x00, 0xFF, 0xD9);
  }

  private static byte[] bytes(int... values) {
    byte[] out = new byte[values.length];
    for (int i = 0; i < values.length; i++) {
      out[i] = (byte) values[i];
    }
    return out;
  }

  private static COSArray box(int size) {
    COSArray box = new COSArray();
    box.add(COSInteger.get(0));
    box.add(COSInteger.get(0));
    box.add(COSInteger.get(size));
    box.add(COSInteger.get(size));
    return box;
  }

  private static COSDictionary named(String name, COSStream stream) {
    COSDictionary dictionary = new COSDictionary();
    dictionary.setItem(COSName.getPDFName(name), stream);
    return dictionary;
  }

  /**
   * The PDF with its {@code startxref} offset pointing past the real table, so PDFBox logs a
   * warning and rebuilds the table by scanning the file.
   */
  static byte[] withBrokenXrefOffset(byte[] pdf) {
    String text = new String(pdf, StandardCharsets.ISO_8859_1);
    int start = text.lastIndexOf("startxref");
    int end = text.indexOf("%%EOF", start);
    String fixed =
        text.substring(0, start) + "startxref\n" + (pdf.length * 4L) + "\n" + text.substring(end);
    return fixed.getBytes(StandardCharsets.ISO_8859_1);
  }

  /**
   * One page whose text uses a TrueType font that is not embedded, so PDFBox looks for a system
   * font to stand in and builds its font cache, then a {@link #headingsPage}.
   */
  static byte[] nonEmbeddedTrueType(String line) {
    try (PDDocument document = document()) {
      PDPage page = page(document, Page.letter());
      COSDictionary font = new COSDictionary();
      font.setItem(COSName.TYPE, COSName.FONT);
      font.setItem(COSName.SUBTYPE, COSName.TRUE_TYPE);
      font.setItem(COSName.BASE_FONT, COSName.getPDFName("SyntheticMissingSans"));
      font.setItem(COSName.ENCODING, COSName.WIN_ANSI_ENCODING);
      COSDictionary fonts = new COSDictionary();
      fonts.setItem(COSName.getPDFName("TT1"), font);
      page.getResources().getCOSObject().setItem(COSName.FONT, fonts);
      appendContent(document, page, "BT /TT1 10 Tf 20 700 Td (" + line + ") Tj ET\n");
      document.addPage(page);
      document.addPage(page(document, headingsPage()));
      return save(document);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  private static PDDocument document() {
    PDDocument document = new PDDocument();
    PDDocumentInformation info = new PDDocumentInformation();
    info.setTitle("synthetic " + UUID.randomUUID());
    document.setDocumentInformation(info);
    return document;
  }

  private static PDPage page(PDDocument document, Page spec) throws IOException {
    PDPage page = new PDPage(spec.mediaBox());
    if (spec.cropBox() != null) {
      page.setCropBox(spec.cropBox());
    }
    page.setRotation(spec.rotation());
    PDResources resources = new PDResources();
    COSDictionary fonts = new COSDictionary();
    fonts.setItem(COSName.getPDFName("F1"), font());
    resources.getCOSObject().setItem(COSName.FONT, fonts);
    page.setResources(resources);
    StringBuilder content = new StringBuilder();
    for (Text text : spec.texts()) {
      content.append(textOperators(text, spec.rotation()));
    }
    PDStream stream = new PDStream(document);
    try (OutputStream out = stream.createOutputStream()) {
      out.write(content.toString().getBytes(StandardCharsets.ISO_8859_1));
    }
    page.setContents(stream);
    return page;
  }

  private static void appendContent(PDDocument document, PDPage page, String operators)
      throws IOException {
    byte[] existing;
    try (var in = page.getContents()) {
      existing = in.readAllBytes();
    }
    PDStream stream = new PDStream(document);
    try (OutputStream out = stream.createOutputStream()) {
      out.write(existing);
      out.write(operators.getBytes(StandardCharsets.ISO_8859_1));
    }
    page.setContents(stream);
  }

  // Text that reads left to right on the displayed page: on a page rotated 90 degrees the text
  // runs up the unrotated page.
  private static String textOperators(Text text, int rotation) {
    String matrix =
        rotation == 90
            ? "0 " + text.size() + " " + -text.size() + " 0 " + text.x() + " " + text.y()
            : text.size() + " 0 0 " + text.size() + " " + text.x() + " " + text.y();
    return "BT /F1 1 Tf " + matrix + " Tm (" + escape(text.content()) + ") Tj ET\n";
  }

  private static String escape(String content) {
    StringBuilder out = new StringBuilder();
    for (char c : content.toCharArray()) {
      if (c == '(' || c == ')' || c == '\\') {
        out.append('\\').append(c);
      } else if (c < 0x20 || c > 0x7E) {
        out.append(String.format("\\%03o", (int) c));
      } else {
        out.append(c);
      }
    }
    return out.toString();
  }

  private static COSDictionary font() {
    COSDictionary encoding = new COSDictionary();
    encoding.setItem(COSName.TYPE, COSName.ENCODING);
    encoding.setItem(COSName.BASE_ENCODING, COSName.WIN_ANSI_ENCODING);
    COSArray differences = new COSArray();
    differences.add(COSInteger.get(1));
    differences.add(COSName.getPDFName("uni0001"));
    differences.add(COSName.getPDFName("uni0085"));
    encoding.setItem(COSName.DIFFERENCES, differences);
    COSDictionary font = new COSDictionary();
    font.setItem(COSName.TYPE, COSName.FONT);
    font.setItem(COSName.SUBTYPE, COSName.TYPE1);
    font.setItem(COSName.BASE_FONT, COSName.getPDFName("Helvetica"));
    font.setItem(COSName.ENCODING, encoding);
    return font;
  }

  /** A zlib stream of that many zeros, built by repeating one deflated block (no 1 GB buffer). */
  private static byte[] zerosDeflated(long count) {
    int block = 1 << 20;
    byte[] zeros = new byte[block];
    Deflater deflater = new Deflater(Deflater.BEST_COMPRESSION, true);
    try {
      byte[] first = deflateFlush(deflater, zeros);
      byte[] repeated = deflateFlush(deflater, zeros);
      deflater.finish();
      byte[] end = drain(deflater);
      long blocks = count / block;
      ByteArrayOutputStream out = new ByteArrayOutputStream();
      out.write(0x78);
      out.write(0xDA);
      out.writeBytes(first);
      for (long i = 1; i < blocks; i++) {
        out.writeBytes(repeated);
      }
      out.writeBytes(end);
      // Adler-32 of zeros only: A stays 1, B adds 1 per byte.
      long b = (blocks * block) % 65521;
      long checksum = (b << 16) | 1;
      out.write((int) (checksum >>> 24));
      out.write((int) (checksum >>> 16));
      out.write((int) (checksum >>> 8));
      out.write((int) checksum);
      return out.toByteArray();
    } finally {
      deflater.end();
    }
  }

  private static byte[] deflate(byte[] input) {
    Deflater deflater = new Deflater(Deflater.BEST_COMPRESSION);
    try {
      deflater.setInput(input);
      deflater.finish();
      return drain(deflater);
    } finally {
      deflater.end();
    }
  }

  private static byte[] deflateFlush(Deflater deflater, byte[] input) {
    deflater.setInput(input);
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    byte[] buffer = new byte[1 << 16];
    int count;
    do {
      count = deflater.deflate(buffer, 0, buffer.length, Deflater.SYNC_FLUSH);
      out.write(buffer, 0, count);
    } while (count == buffer.length || !deflater.needsInput());
    return out.toByteArray();
  }

  private static byte[] drain(Deflater deflater) {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    byte[] buffer = new byte[1 << 16];
    while (!deflater.finished()) {
      out.write(buffer, 0, deflater.deflate(buffer));
    }
    return out.toByteArray();
  }

  private static byte[] save(PDDocument document) throws IOException {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    document.save(out);
    return out.toByteArray();
  }
}
