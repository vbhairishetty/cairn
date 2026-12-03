package app.cairn.extract.internal;

import java.nio.file.Path;
import java.time.Duration;
import java.util.UUID;
import org.springframework.util.unit.DataSize;

/**
 * A stand-in for the application in a test that kills the parent while its real extraction child
 * runs. Arguments: work folder, time limit in ms. Once the extractor has prepared the work folder,
 * it creates a named pipe with a generated name there and hands it to the real child, which blocks
 * opening it. Prints {@code child <pid>} once the child starts, then waits for the child.
 */
public final class ExtractorHelperMain {

  private ExtractorHelperMain() {}

  public static void main(String[] args) throws Exception {
    ExtractProperties properties =
        new ExtractProperties(
            Path.of(args[0]),
            DataSize.ofMegabytes(256),
            DataSize.ofMegabytes(4),
            Duration.ofMillis(Long.parseLong(args[1])));
    IsolatedTextExtractor extractor =
        new IsolatedTextExtractor(
            properties,
            50,
            10L * 1024 * 1024,
            TextExtractorMain.class.getName(),
            Path.of(System.getProperty("java.home")),
            handle -> {
              System.out.println("child " + handle.pid());
              System.out.flush();
            },
            step -> {});
    Path pipe = Path.of(args[0]).resolve("extract-" + UUID.randomUUID() + ".part");
    if (new ProcessBuilder("mkfifo", pipe.toString()).start().waitFor() != 0) {
      throw new IllegalStateException("mkfifo failed");
    }
    extractor.runChild(pipe);
  }
}
