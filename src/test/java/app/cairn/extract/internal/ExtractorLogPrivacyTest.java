package app.cairn.extract.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import app.cairn.LogPrivacyScan;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.util.unit.DataSize;

/**
 * Criterion 13 (TM-08): on every failure path, with golden SBC text in the child's output or the
 * stream, neither the text nor the temporary file name reaches the logs, the exception message, a
 * cause or a suppressed exception. Values are checked by containment, never printed.
 */
@ExtendWith(OutputCaptureExtension.class)
class ExtractorLogPrivacyTest {

  private static final String POISON =
      LogPrivacyScan.documentValues().values().stream()
          .filter(value -> value.length() > 20 && !value.contains("\n"))
          .findFirst()
          .orElseThrow();

  @TempDir Path dataDir;

  private final List<String> fileNames = new CopyOnWriteArrayList<>();

  @Test
  void aChildThatCannotStart(CapturedOutput output) {
    Throwable thrown =
        catchThrowable(() -> extract(extractor(Duration.ofSeconds(30), missingJava()), "cell"));

    assertClean(thrown, output);
  }

  @Test
  void aCopyThatFails(CapturedOutput output) {
    InputStream failing =
        new InputStream() {
          @Override
          public int read() throws IOException {
            throw new IOException(POISON);
          }
        };

    Throwable thrown =
        catchThrowable(
            () -> extractor(Duration.ofSeconds(30), java()).extract(UUID.randomUUID(), failing));

    assertClean(thrown, output);
  }

  @Test
  void aTimeoutIsARefusalThatCarriesNoText(CapturedOutput output) {
    ExtractionResult result =
        extract(extractor(Duration.ofSeconds(1), java()), "out " + POISON, "sleep");

    assertThat(result.toString().contains(POISON)).isFalse();
    assertCleanOutput(output);
  }

  @Test
  void outputOverTheCap(CapturedOutput output) {
    Throwable thrown =
        catchThrowable(() -> extract(extractor(Duration.ofSeconds(30), java()), "flood " + POISON));

    assertClean(thrown, output);
  }

  @Test
  void outputThatBreaksTheGrammar(CapturedOutput output) {
    Throwable thrown =
        catchThrowable(() -> extract(extractor(Duration.ofSeconds(30), java()), "out " + POISON));

    assertClean(thrown, output);
  }

  @Test
  void anInterrupt(CapturedOutput output) throws InterruptedException {
    AtomicReference<Thread> caller = new AtomicReference<>();
    IsolatedTextExtractor extractor =
        extractor(Duration.ofSeconds(30), java(), handle -> caller.get().interrupt());
    AtomicReference<Throwable> thrown = new AtomicReference<>();
    Thread thread =
        new Thread(
            () -> thrown.set(catchThrowable(() -> extract(extractor, "out " + POISON, "sleep"))));
    caller.set(thread);

    thread.start();
    thread.join(Duration.ofSeconds(20));

    assertClean(thrown.get(), output);
  }

  private void assertClean(Throwable thrown, CapturedOutput output) {
    assertThat(thrown).isExactlyInstanceOf(ExtractionFailedException.class).hasNoCause();
    assertThat(thrown.getMessage()).isEqualTo(ExtractionFailedException.MESSAGE);
    assertThat(thrown.getSuppressed()).isEmpty();
    assertThat(fileNames)
        .allSatisfy(name -> assertThat(thrown.toString().contains(name)).isFalse());
    assertCleanOutput(output);
  }

  private void assertCleanOutput(CapturedOutput output) {
    // The generated name was seen before it was deleted, so the checks below test something.
    assertThat(fileNames).isNotEmpty();
    String all = output.getAll();
    assertThat(all.contains(POISON)).isFalse();
    assertThat(LogPrivacyScan.offences(all)).isEmpty();
    assertThat(fileNames).allSatisfy(name -> assertThat(all.contains(name)).isFalse());
  }

  private Path java() {
    return Path.of(System.getProperty("java.home"));
  }

  private Path missingJava() {
    return dataDir.resolve("no-such-java-home");
  }

  private IsolatedTextExtractor extractor(Duration timeout, Path javaHome) {
    return extractor(timeout, javaHome, handle -> {});
  }

  private IsolatedTextExtractor extractor(
      Duration timeout, Path javaHome, Consumer<ProcessHandle> onStart) {
    Path work = dataDir.resolve("extract");
    return new IsolatedTextExtractor(
        new ExtractProperties(work, DataSize.ofMegabytes(256), DataSize.ofMegabytes(1), timeout),
        50,
        10L * 1024 * 1024,
        ScriptedChildMain.class.getName(),
        javaHome,
        handle -> {
          fileNames.addAll(names(work));
          onStart.accept(handle);
        },
        step -> fileNames.addAll(names(work)));
  }

  private static List<String> names(Path work) {
    try (Stream<Path> files = Files.list(work)) {
      return files.map(file -> file.getFileName().toString()).toList();
    } catch (IOException e) {
      throw new IllegalStateException("cannot list the work folder");
    }
  }

  private static ExtractionResult extract(IsolatedTextExtractor extractor, String... script) {
    byte[] bytes = (String.join("\n", script) + "\n").getBytes(StandardCharsets.UTF_8);
    return extractor.extract(UUID.randomUUID(), new ByteArrayInputStream(bytes));
  }
}
