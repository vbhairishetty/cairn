package app.cairn.extract.internal;

import java.io.IOException;
import java.io.OutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.TreeSet;

/**
 * A stand-in child for {@link IsolatedTextExtractorTest}: it is started with the same command line
 * as the real child, but reads its "PDF" as a script, one command per line:
 *
 * <ul>
 *   <li>{@code out <text>} prints the text as a line
 *   <li>{@code cell <text>} prints a valid cell line with the text, on the next row of page 1
 *   <li>{@code cells <count> <length>} prints that many valid cells of that text length, 10,000
 *       rows a page
 *   <li>{@code flood [text]} prints cell lines with the text until it is killed; {@code #} is a
 *       comment
 *   <li>{@code stderr <bytes>} writes that many bytes to stderr
 *   <li>{@code env}, {@code cwd}, {@code args}, {@code stdin} print a cell describing the
 *       environment's names and values, the working directory, the arguments, or what stdin gives
 *   <li>{@code sleep} blocks forever; {@code exit <code>} ends with that exit code
 * </ul>
 */
public final class ScriptedChildMain {

  private static int row;

  private ScriptedChildMain() {}

  public static void main(String[] args) throws Exception {
    PrintStream out = new PrintStream(System.out, false, StandardCharsets.UTF_8);
    List<String> script = Files.readAllLines(Path.of(args[0]), StandardCharsets.UTF_8);
    for (String command : script) {
      run(command, args, out);
    }
    out.flush();
  }

  private static void run(String command, String[] args, PrintStream out) throws Exception {
    String[] parts = command.split(" ", 2);
    String rest = parts.length > 1 ? parts[1] : "";
    switch (parts[0]) {
      case "out" -> out.print(rest + "\n");
      case "cell" -> out.print(cell(1, row++, rest));
      case "cells" -> cells(rest, out);
      case "flood" -> flood(out, rest.isEmpty() ? "a".repeat(1_000) : rest);
      case "#" -> {
        // a comment, used to pad a script to a size
      }
      case "stderr" -> stderr(Integer.parseInt(rest));
      case "env" -> out.print(cell(1, row++, String.join(",", new TreeSet<>(env()))));
      case "cwd" -> out.print(cell(1, row++, Path.of("").toAbsolutePath().toString()));
      case "args" -> out.print(cell(1, row++, String.join(" ", args)));
      case "stdin" -> out.print(cell(1, row++, "stdin " + System.in.read()));
      case "sleep" -> {
        out.flush();
        Thread.sleep(Long.MAX_VALUE);
      }
      case "exit" -> {
        out.flush();
        System.exit(Integer.parseInt(rest));
      }
      default -> throw new IllegalArgumentException("unknown script command");
    }
  }

  private static List<String> env() {
    return System.getenv().entrySet().stream().map(e -> e.getKey() + "=" + e.getValue()).toList();
  }

  private static void cells(String rest, PrintStream out) {
    String[] counts = rest.split(" ");
    int count = Integer.parseInt(counts[0]);
    String text = "a".repeat(Integer.parseInt(counts[1]));
    for (int i = 0; i < count; i++) {
      out.print(cell(1 + i / 10_000, i % 10_000, text));
    }
  }

  private static void flood(PrintStream out, String text) {
    String line = cell(1, 0, text);
    while (true) {
      out.print(line);
    }
  }

  private static void stderr(int bytes) throws IOException {
    OutputStream err = System.err;
    err.write(new byte[bytes]);
    err.flush();
  }

  static String cell(int page, int row, String text) {
    return "{\"page\":"
        + page
        + ",\"section\":\"other\",\"row\":"
        + row
        + ",\"col\":0,\"text\":\""
        + text.replace("\\", "\\\\").replace("\"", "\\\"")
        + "\",\"bbox\":[1,2,3,4]}\n";
  }
}
