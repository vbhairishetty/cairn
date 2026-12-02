package app.cairn.fixtures;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** TM-17: no PDF is ever tracked by git, whatever the case of its extension. */
class FixturePdfNotTrackedSecurityTest {

  private static final String PDF_PATHSPEC = ":(icase)*.pdf";

  @TempDir Path dir;

  @Test
  void noPdfIsTrackedInTheRepository() throws Exception {
    String tracked = git(Path.of("").toAbsolutePath(), "ls-files", PDF_PATHSPEC);

    assertThat(tracked).isEmpty();
  }

  @Test
  void theCheckCatchesAMixedCasePdfInATemporaryRepository() throws Exception {
    git(dir, "init", "--quiet");
    Files.writeString(dir.resolve("x.Pdf"), "synthetic");
    git(dir, "add", "--force", "x.Pdf");

    String tracked = git(dir, "ls-files", PDF_PATHSPEC);

    assertThat(tracked.strip()).isEqualTo("x.Pdf");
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
