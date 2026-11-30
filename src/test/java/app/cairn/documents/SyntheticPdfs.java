package app.cairn.documents;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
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
