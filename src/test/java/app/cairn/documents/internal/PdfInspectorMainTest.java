package app.cairn.documents.internal;

import static org.assertj.core.api.Assertions.assertThat;

import app.cairn.documents.SyntheticPdfs;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The child's logic, run in this JVM for speed; uploads only ever run it in a child process. */
class PdfInspectorMainTest {

  @TempDir Path dir;

  @Test
  void pdfWithinTheLimitIsAcceptedWithItsPageCount() throws IOException {
    assertThat(PdfInspectorMain.inspect(write(SyntheticPdfs.withPages(50)), 50))
        .isEqualTo("accepted 50");
  }

  @Test
  void pdfOverTheLimitIsTooManyPages() throws IOException {
    assertThat(PdfInspectorMain.inspect(write(SyntheticPdfs.withPages(51)), 50))
        .isEqualTo("too_many_pages");
  }

  @Test
  void encryptedPdfsAreRefused() throws IOException {
    assertThat(PdfInspectorMain.inspect(write(SyntheticPdfs.encryptedWithUserPassword()), 50))
        .isEqualTo("encrypted_pdf");
    assertThat(PdfInspectorMain.inspect(write(SyntheticPdfs.encryptedWithOwnerPasswordOnly()), 50))
        .isEqualTo("encrypted_pdf");
  }

  @Test
  void unreadableAndPagelessFilesAreNotAPdf() throws IOException {
    assertThat(PdfInspectorMain.inspect(write(SyntheticPdfs.magicBytesThenGarbage()), 50))
        .isEqualTo("not_a_pdf");
    assertThat(PdfInspectorMain.inspect(write(SyntheticPdfs.withoutPages()), 50))
        .isEqualTo("not_a_pdf");
  }

  private Path write(byte[] bytes) throws IOException {
    return Files.write(dir.resolve("input.bin"), bytes);
  }
}
