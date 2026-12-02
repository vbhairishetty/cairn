package app.cairn.fixtures;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * TM-17: no PDF is ever tracked by git, whatever the case of its extension or its file name. The
 * checks need a git checkout.
 */
class FixturePdfNotTrackedSecurityTest {

  private static final String PDF_PATHSPEC = ":(icase)*.pdf";
  private static final String MAGIC = "%PDF-";
  private static final int HEADER_WINDOW = 1024;

  @TempDir Path dir;

  @Test
  void noPdfIsTrackedInTheRepository() throws Exception {
    String tracked = git(Path.of("").toAbsolutePath(), "ls-files", PDF_PATHSPEC);

    assertThat(tracked).isEmpty();
  }

  @Test
  void noTrackedFileIsAPdfUnderAnotherName() throws Exception {
    assertThat(trackedFilesWithPdfHeader(Path.of("").toAbsolutePath())).isEmpty();
  }

  @Test
  void theCheckCatchesMixedCasePdfsAtTheRootAndInSubfolders() throws Exception {
    git(dir, "init", "--quiet");
    Files.writeString(dir.resolve("x.Pdf"), "synthetic");
    Files.createDirectories(dir.resolve("a/b"));
    Files.writeString(dir.resolve("a/b/y.PDF"), "synthetic");
    git(dir, "add", "--force", "x.Pdf", "a/b/y.PDF");

    String tracked = git(dir, "ls-files", PDF_PATHSPEC);

    assertThat(tracked.strip().split("\n")).containsExactlyInAnyOrder("x.Pdf", "a/b/y.PDF");
  }

  @Test
  void theCheckCatchesAPdfRenamedToAnotherExtension() throws Exception {
    git(dir, "init", "--quiet");
    Files.writeString(dir.resolve("renamed.bin"), "%PDF-1.7\nsynthetic body\n");
    Files.writeString(dir.resolve("notes.txt"), "plain synthetic text\n");
    git(dir, "add", "renamed.bin", "notes.txt");

    assertThat(trackedFilesWithPdfHeader(dir)).containsExactly("renamed.bin");
  }

  // A file counts when the PDF marker sits at the start of a line in its first 1 KB.
  private static List<String> trackedFilesWithPdfHeader(Path repoDir) throws Exception {
    List<String> found = new ArrayList<>();
    for (String name : git(repoDir, "ls-files").split("\n")) {
      if (name.isBlank()) {
        continue;
      }
      Path file = repoDir.resolve(name);
      if (!Files.isRegularFile(file)) {
        continue;
      }
      byte[] head;
      try (InputStream in = Files.newInputStream(file)) {
        head = in.readNBytes(HEADER_WINDOW);
      }
      String text = new String(head, StandardCharsets.ISO_8859_1);
      if (text.startsWith(MAGIC) || text.contains("\n" + MAGIC) || text.contains("\r" + MAGIC)) {
        found.add(name);
      }
    }
    return found;
  }

  private static String git(Path workDir, String... args) throws IOException, InterruptedException {
    String[] command = new String[args.length + 1];
    command[0] = "git";
    System.arraycopy(args, 0, command, 1, args.length);
    Process process =
        new ProcessBuilder(command).directory(workDir.toFile()).redirectErrorStream(true).start();
    String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
    assertThat(process.waitFor(30, TimeUnit.SECONDS)).isTrue();
    assertThat(process.exitValue()).as("git %s output: %s", args[0], output).isZero();
    return output;
  }
}
