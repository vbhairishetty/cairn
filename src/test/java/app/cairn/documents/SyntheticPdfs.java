package app.cairn.documents;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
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
