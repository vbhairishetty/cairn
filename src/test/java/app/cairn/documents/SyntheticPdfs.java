package app.cairn.documents;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.UUID;
import java.util.zip.Deflater;
import java.util.zip.DeflaterOutputStream;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDDocumentInformation;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.encryption.AccessPermission;
import org.apache.pdfbox.pdmodel.encryption.StandardProtectionPolicy;

/**
 * Synthetic PDFs for upload tests, built in memory. Each call returns different bytes (a random
 * title), so tests never collide on SHA-256 unless they reuse one array on purpose.
 */
public final class SyntheticPdfs {

  private SyntheticPdfs() {}

  /** A valid, unencrypted PDF with the given number of blank pages. */
  public static byte[] withPages(int pages) {
    try (PDDocument document = blank(pages)) {
      return save(document);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  /** A one-page PDF that needs a user password to open. */
  public static byte[] encryptedWithUserPassword() {
    return encrypted("synthetic-user-password");
  }

  /** A one-page PDF that opens without a password but is encrypted with an owner password. */
  public static byte[] encryptedWithOwnerPasswordOnly() {
    return encrypted("");
  }

  /** Starts with the PDF magic bytes but is not a PDF. */
  public static byte[] magicBytesThenGarbage() {
    return ("%PDF-1.7\n" + UUID.randomUUID() + "\nthis is not a pdf body\n")
        .getBytes(StandardCharsets.US_ASCII);
  }

  /** A PDF whose page tree is empty. */
  public static byte[] withoutPages() {
    return withPages(0);
  }

  /** An HTML page, which a client may still label as {@code application/pdf}. */
  public static byte[] htmlPretendingToBePdf() {
    return "<html><body>synthetic, not a pdf</body></html>".getBytes(StandardCharsets.US_ASCII);
  }

  /**
   * About 7 MB of small objects with a broken cross-reference offset, so PDFBox must scan the whole
   * file to rebuild the table. Opening it takes far longer than a short test time limit.
   */
  public static byte[] slowToOpen() {
    StringBuilder pdf = new StringBuilder(8_000_000);
    pdf.append("%PDF-1.7\n% ").append(UUID.randomUUID()).append('\n');
    pdf.append("1 0 obj\n<< /Type /Catalog /Pages 2 0 R >>\nendobj\n");
    pdf.append("2 0 obj\n<< /Type /Pages /Kids [3 0 R] /Count 1 >>\nendobj\n");
    pdf.append("3 0 obj\n<< /Type /Page /Parent 2 0 R /MediaBox [0 0 612 792] >>\nendobj\n");
    for (int number = 4; number < 200_000; number++) {
      pdf.append(number).append(" 0 obj\n<< /N ").append(number).append(" >>\nendobj\n");
    }
    pdf.append("trailer\n<< /Root 1 0 R /Size 200000 >>\nstartxref\n999999999\n%%EOF\n");
    return pdf.toString().getBytes(StandardCharsets.US_ASCII);
  }

  /**
   * A decompression bomb: about 1 KB on disk per MB of {@code inflatedBytes}. Its catalog sits in a
   * FlateDecode object stream after that many zeros, so opening it inflates all of them (256 MB
   * takes about half a second of parser CPU).
   */
  public static byte[] objectStreamFlateBomb(int inflatedBytes) {
    String catalog = "<< /Type /Catalog /Pages 3 0 R >>";
    String pages = "<< /Type /Pages /Kids [4 0 R] /Count 1 >>";
    String page = "<< /Type /Page /Parent 3 0 R /MediaBox [0 0 612 792] >>";
    int pagesOffset = inflatedBytes + catalog.length() + 1;
    int pageOffset = pagesOffset + pages.length() + 1;
    String header = "2 " + inflatedBytes + " 3 " + pagesOffset + " 4 " + pageOffset + "\n";
    try {
      ByteArrayOutputStream deflated = new ByteArrayOutputStream();
      try (DeflaterOutputStream out =
          new DeflaterOutputStream(deflated, new Deflater(Deflater.BEST_COMPRESSION), 1 << 16)) {
        out.write(header.getBytes(StandardCharsets.US_ASCII));
        byte[] zeros = new byte[1 << 20];
        for (int left = inflatedBytes; left > 0; left -= zeros.length) {
          out.write(zeros, 0, Math.min(left, zeros.length));
        }
        out.write((catalog + " " + pages + " " + page).getBytes(StandardCharsets.US_ASCII));
      }
      return bombFile(deflated.toByteArray(), header.length());
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  /**
   * Ways to write the bomb's object-stream header that PDFBox accepts. The security review used
   * them to slip past a strict stream scanner.
   */
  public enum BombSpelling {
    STANDARD("/Filter /FlateDecode", ">>\nstream\n", ""),
    SPACE_BEFORE_LINE_FEED("/Filter /FlateDecode", ">>\nstream \n", ""),
    TWO_SPACES_BEFORE_CRLF("/Filter /FlateDecode", ">>\nstream  \r\n", ""),
    TAB_BEFORE_LINE_FEED("/Filter /FlateDecode", ">>\nstream\t\n", ""),
    COMMENT_AFTER_DICTIONARY("/Filter /FlateDecode", ">> %c\nstream\n", ""),
    COMMENT_LINE_BEFORE_STREAM("/Filter /FlateDecode", ">>\n%c\n\nstream\n", ""),
    DUPLICATE_FILTER("/Filter /DCTDecode /Filter /FlateDecode", ">>\nstream\n", ""),
    INDIRECT_FILTER("/Filter 6 0 R", ">>\nstream\n", "6 0 obj\n/FlateDecode\nendobj\n");

    private final String filter;
    private final String streamStart;
    private final String extraObjects;

    BombSpelling(String filter, String streamStart, String extraObjects) {
      this.filter = filter;
      this.streamStart = streamStart;
      this.extraObjects = extraObjects;
    }
  }

  /** {@link #largeObjectStreamBomb(BombSpelling)} with the standard spelling. */
  public static byte[] largeObjectStreamBomb() {
    return largeObjectStreamBomb(BombSpelling.STANDARD);
  }

  /**
   * The security review's bomb in the given spelling: about 9.7 MB on disk, one object stream
   * holding about 9.5 GB of deflated zeros, a broken {@code startxref}.
   */
  public static byte[] largeObjectStreamBomb(BombSpelling spelling) {
    return largeBombFile(LargeBombStream.BYTES, "5 0\n".length(), spelling);
  }

  // Built once on first use; every spelling shares the same 9.7 MB stream.
  private static final class LargeBombStream {
    static final byte[] BYTES = largeBombStream();
  }

  /**
   * The bomb's object stream. Building it by deflating 9.5 GB would take a minute, so one block of
   * a megabyte of zeros is deflated once and repeated: after the first block the window holds only
   * zeros, so every later block decodes the same way. The zlib trailer carries the true checksum,
   * so the stream is valid end to end.
   */
  private static byte[] largeBombStream() {
    int megabytes = 9_060;
    String header = "5 0\n";
    String object = "<< /Synthetic true >>";
    byte[] prefix = (header + object).getBytes(StandardCharsets.US_ASCII);
    byte[] zeros = new byte[1 << 20];
    Deflater deflater = new Deflater(Deflater.BEST_COMPRESSION, true);
    try {
      byte[] start = deflateFlush(deflater, prefix);
      byte[] first = deflateFlush(deflater, zeros);
      byte[] repeated = deflateFlush(deflater, zeros);
      if (!Arrays.equals(repeated, deflateFlush(deflater, zeros))) {
        throw new IllegalStateException("deflate blocks of zeros are not stable");
      }
      deflater.finish();
      byte[] end = drain(deflater);
      ByteArrayOutputStream stream =
          new ByteArrayOutputStream(start.length + repeated.length * megabytes + 64);
      stream.write(0x78);
      stream.write(0xDA);
      stream.writeBytes(start);
      stream.writeBytes(first);
      // The end block depends only on a window of zeros, so it fits after any number of copies.
      for (int i = 1; i < megabytes; i++) {
        stream.writeBytes(repeated);
      }
      stream.writeBytes(end);
      long checksum = adler32(prefix, (long) megabytes << 20);
      stream.write((int) (checksum >>> 24));
      stream.write((int) (checksum >>> 16));
      stream.write((int) (checksum >>> 8));
      stream.write((int) checksum);
      return stream.toByteArray();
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

  // Adler-32 of the prefix followed by zeroCount zeros; a zero leaves A alone and adds A to B.
  private static long adler32(byte[] prefix, long zeroCount) {
    long a = 1;
    long b = 0;
    for (byte value : prefix) {
      a = (a + (value & 0xFF)) % 65521;
      b = (b + a) % 65521;
    }
    b = (b + (zeroCount % 65521) * a) % 65521;
    return (b << 16) | a;
  }

  private static byte[] largeBombFile(byte[] objectStream, int first, BombSpelling spelling) {
    ByteArrayOutputStream pdf = new ByteArrayOutputStream(objectStream.length + 1024);
    pdf.writeBytes(
        ("%PDF-1.7\n% "
                + UUID.randomUUID()
                + "\n1 0 obj\n<< /Type /Catalog /Pages 2 0 R >>\nendobj\n"
                + "2 0 obj\n<< /Type /Pages /Kids [3 0 R] /Count 1 >>\nendobj\n"
                + "3 0 obj\n<< /Type /Page /Parent 2 0 R /MediaBox [0 0 612 792] >>\nendobj\n"
                + spelling.extraObjects
                + "4 0 obj\n<< /Type /ObjStm /N 1 /First "
                + first
                + " /Length "
                + objectStream.length
                + " "
                + spelling.filter
                + " "
                + spelling.streamStart)
            .getBytes(StandardCharsets.US_ASCII));
    pdf.writeBytes(objectStream);
    pdf.writeBytes(
        "\nendstream\nendobj\ntrailer\n<< /Root 1 0 R /Size 7 >>\nstartxref\n999999999\n%%EOF\n"
            .getBytes(StandardCharsets.US_ASCII));
    return pdf.toByteArray();
  }

  private static byte[] bombFile(byte[] objectStream, int first) throws IOException {
    ByteArrayOutputStream pdf = new ByteArrayOutputStream(objectStream.length + 1024);
    ascii(pdf, "%PDF-1.7\n% " + UUID.randomUUID() + "\n");
    int objectStreamOffset = pdf.size();
    ascii(
        pdf,
        "1 0 obj\n<< /Type /ObjStm /N 3 /First "
            + first
            + " /Length "
            + objectStream.length
            + " /Filter /FlateDecode >>\nstream\n");
    pdf.write(objectStream);
    ascii(pdf, "\nendstream\nendobj\n");
    int xrefOffset = pdf.size();
    // Columns: type (1 byte), offset or object stream number (4), generation or index (2).
    ByteArrayOutputStream entries = new ByteArrayOutputStream();
    entry(entries, 0, 0, 0xFFFF);
    entry(entries, 1, objectStreamOffset, 0);
    entry(entries, 2, 1, 0);
    entry(entries, 2, 1, 1);
    entry(entries, 2, 1, 2);
    entry(entries, 1, xrefOffset, 0);
    ascii(
        pdf,
        "5 0 obj\n<< /Type /XRef /Size 6 /W [1 4 2] /Root 2 0 R /Length "
            + entries.size()
            + " >>\nstream\n");
    pdf.write(entries.toByteArray());
    ascii(pdf, "\nendstream\nendobj\nstartxref\n" + xrefOffset + "\n%%EOF\n");
    return pdf.toByteArray();
  }

  private static void entry(ByteArrayOutputStream out, int type, int field2, int field3) {
    out.write(type);
    out.write(field2 >>> 24);
    out.write(field2 >>> 16);
    out.write(field2 >>> 8);
    out.write(field2);
    out.write(field3 >>> 8);
    out.write(field3);
  }

  private static void ascii(ByteArrayOutputStream out, String text) throws IOException {
    out.write(text.getBytes(StandardCharsets.US_ASCII));
  }

  private static byte[] encrypted(String userPassword) {
    try (PDDocument document = blank(1)) {
      StandardProtectionPolicy policy =
          new StandardProtectionPolicy(
              "synthetic-owner-password", userPassword, new AccessPermission());
      policy.setEncryptionKeyLength(256);
      document.protect(policy);
      return save(document);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  private static PDDocument blank(int pages) {
    PDDocument document = new PDDocument();
    PDDocumentInformation info = new PDDocumentInformation();
    info.setTitle("synthetic " + UUID.randomUUID());
    document.setDocumentInformation(info);
    for (int i = 0; i < pages; i++) {
      document.addPage(new PDPage());
    }
    return document;
  }

  private static byte[] save(PDDocument document) throws IOException {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    document.save(out);
    return out.toByteArray();
  }
}
