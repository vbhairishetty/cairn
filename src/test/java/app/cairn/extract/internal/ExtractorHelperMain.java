package app.cairn.extract.internal;

import java.nio.file.Path;
import java.time.Duration;
import org.springframework.util.unit.DataSize;

/**
 * A stand-in for the application in a test that kills the parent while its real extraction child
 * runs. Arguments: work folder, the generated file to hand to the child, time limit in ms. Prints
 * {@code child <pid>} once the child starts, then waits for the child.
 */
public final class ExtractorHelperMain {

  private ExtractorHelperMain() {}

  public static void main(String[] args) {
    ExtractProperties properties =
        new ExtractProperties(
            Path.of(args[0]),
            DataSize.ofMegabytes(256),
            DataSize.ofMegabytes(4),
            Duration.ofMillis(Long.parseLong(args[2])));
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
    extractor.runChild(Path.of(args[1]));
  }
}
