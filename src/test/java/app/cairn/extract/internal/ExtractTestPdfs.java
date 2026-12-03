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

  /**
   * One page with a text line and an image XObject of 20,000 x 20,000 RGB pixels (1.2 GB decoded),
   * stored as two nested Flate layers of zeros so the file stays a few kilobytes.
   */
  static byte[] hugeImageWithTextLine(String line) {
    try (PDDocument document = document()) {
      PDPage page = page(document, Page.letter(new Text(20, 700, 10, line)));
      COSStream image = document.getDocument().createCOSStream();
      image.setItem(COSName.TYPE, COSName.XOBJECT);
      image.setItem(COSName.SUBTYPE, COSName.IMAGE);
      image.setInt(COSName.WIDTH, 20_000);
      image.setInt(COSName.HEIGHT, 20_000);
      image.setInt(COSName.BITS_PER_COMPONENT, 8);
      image.setItem(COSName.COLORSPACE, COSName.DEVICERGB);
      COSArray filters = new COSArray();
      filters.add(COSName.FLATE_DECODE);
      filters.add(COSName.FLATE_DECODE);
      image.setItem(COSName.FILTER, filters);
      byte[] inner = zerosDeflated(20_000L * 20_000 * 3);
      try (OutputStream out = image.createRawOutputStream()) {
        out.write(deflate(inner));
      }
      page.getResources().getCOSObject().setItem(COSName.XOBJECT, xobjects(image));
      appendContent(document, page, "q 100 0 0 100 300 300 cm /Im1 Do Q\n");
      document.addPage(page);
      return save(document);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  private static COSDictionary xobjects(COSStream image) {
    COSDictionary xobjects = new COSDictionary();
    xobjects.setItem(COSName.getPDFName("Im1"), image);
    return xobjects;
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
