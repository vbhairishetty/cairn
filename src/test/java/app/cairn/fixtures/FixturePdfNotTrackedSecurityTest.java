package app.cairn.fixtures;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * TM-17: no PDF is ever tracked by git, whatever the case of its extension or its file name. The
 * checks need a git checkout.
 */
class FixturePdfNotTrackedSecurityTest {

  private static final String PDF_PATHSPEC = ":(icase)*.pdf";
  // Built in two parts so this file does not contain the marker itself.
  private static final String MAGIC = "%PDF" + "-";
  private static final Pattern NUL = Pattern.compile("\0");
  // Text that names the marker in its first 1 KB (the upload rule); it is not a PDF.
  private static final Set<String> HEADER_ALLOWLIST = Set.of(".claude/rules/security.md");
  // The repository tracks no binary file today.
  private static final Set<String> BINARY_ALLOWLIST = Set.of();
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
  void noTrackedFileIsBinaryOutsideTheAllowlist() throws Exception {
    assertThat(trackedBinaryFiles(Path.of("").toAbsolutePath())).isEmpty();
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
    Files.writeString(dir.resolve("renamed.bin"), MAGIC + "1.7\nsynthetic body\n");
    Files.writeString(dir.resolve("notes.txt"), "plain synthetic text\n");
    git(dir, "add", "renamed.bin", "notes.txt");

    assertThat(trackedFilesWithPdfHeader(dir)).containsExactly("renamed.bin");
  }

  @Test
  void theCheckCatchesAPdfWithANonAsciiName() throws Exception {
    git(dir, "init", "--quiet");
    String name = "r\u00e9sum\u00e9.bin";
    Files.writeString(dir.resolve(name), MAGIC + "1.7\nsynthetic body\n");
    git(dir, "add", name);

    assertThat(trackedFilesWithPdfHeader(dir)).hasSize(1);
  }

  @Test
  void theCheckCatchesABomPrefixedPdf() throws Exception {
    git(dir, "init", "--quiet");
    byte[] body = (MAGIC + "1.7\nsynthetic body\n").getBytes(StandardCharsets.ISO_8859_1);
    byte[] bom = {(byte) 0xEF, (byte) 0xBB, (byte) 0xBF};
    Files.write(dir.resolve("bom.bin"), concat(bom, body));
    git(dir, "add", "bom.bin");

    assertThat(trackedFilesWithPdfHeader(dir)).containsExactly("bom.bin");
  }

  @Test
  void theCheckCatchesAPdfWithJunkBytesBeforeTheHeader() throws Exception {
    git(dir, "init", "--quiet");
    byte[] junk = new byte[2000];
    byte[] body = (MAGIC + "1.7\nsynthetic body\n").getBytes(StandardCharsets.ISO_8859_1);
    Files.write(dir.resolve("junk.bin"), concat(junk, body));
    git(dir, "add", "junk.bin");

    assertThat(trackedFilesWithPdfHeader(dir)).isEmpty();
    assertThat(trackedBinaryFiles(dir)).containsExactly("junk.bin");
  }

  private static byte[] concat(byte[] first, byte[] second) {
    byte[] all = new byte[first.length + second.length];
    System.arraycopy(first, 0, all, 0, first.length);
    System.arraycopy(second, 0, all, first.length, second.length);
    return all;
  }

  // Tracked files that hold the PDF marker anywhere in their first 1 KB. Paths come from
  // `ls-files -z`, so non-ASCII names are not quoted.
  private static List<String> trackedFilesWithPdfHeader(Path repoDir) throws Exception {
    List<String> found = new ArrayList<>();
    for (String name : NUL.split(git(repoDir, "ls-files", "-z"))) {
      if (name.isEmpty()) {
        continue;
      }
      Path file = repoDir.resolve(name);
      // Skipped on purpose: allowlisted text, and a symlink (it holds a path, not content).
      if (HEADER_ALLOWLIST.contains(name) || Files.isSymbolicLink(file)) {
        continue;
      }
      assertThat(Files.isRegularFile(file)).as("tracked path is a regular file").isTrue();
      byte[] head;
      try (InputStream in = Files.newInputStream(file)) {
        head = in.readNBytes(HEADER_WINDOW);
      }
      if (new String(head, StandardCharsets.ISO_8859_1).contains(MAGIC)) {
        found.add(name);
      }
    }
    return found;
  }

  // Tracked files that git treats as binary (index state "i/-text"), minus the allowlist.
  private static List<String> trackedBinaryFiles(Path repoDir) throws Exception {
    List<String> found = new ArrayList<>();
    for (String entry : NUL.split(git(repoDir, "ls-files", "-z", "--eol"))) {
      if (entry.isEmpty()) {
        continue;
      }
      int tab = entry.indexOf('\t');
      String name = entry.substring(tab + 1);
      if (entry.startsWith("i/-text") && !BINARY_ALLOWLIST.contains(name)) {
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
