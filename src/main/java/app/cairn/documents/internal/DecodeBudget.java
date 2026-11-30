package app.cairn.documents.internal;

import java.io.BufferedInputStream;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.Inflater;
import java.util.zip.InflaterInputStream;

/**
 * Counts how many bytes the streams of a PDF decode to, before any parser opens it, and stops as
 * soon as the total passes a budget. Nothing decoded is kept. Pure logic over the file's bytes.
 *
 * <p>Every {@code stream} keyword after a dictionary starts a stream. Its declared filter chain is
 * decoded stage by stage (FlateDecode, ASCIIHexDecode, ASCII85Decode, RunLengthDecode, LZWDecode);
 * the output of every stage counts. Each decoder stops at its own end marker, so neither {@code
 * /Length} nor a stray {@code endstream} can hide data. A chain that starts with any other filter
 * (images, Crypt, an indirect or unreadable {@code /Filter}) counts the stream's raw length, and
 * its data is also tried as Flate, so a misread dictionary cannot hide a Flate bomb.
 */
final class DecodeBudget {

  private static final byte[] STREAM = ascii("stream");
  private static final byte[] ENDSTREAM = ascii("endstream");
  private static final int BUFFER = 64 * 1024;

  private DecodeBudget() {}

  /** Returns true when the decoded streams of {@code pdf} add up to more than {@code budget}. */
  static boolean exceeds(byte[] pdf, long budget) {
    Counter counter = new Counter(budget);
    try {
      for (int at = indexOf(pdf, STREAM, 0); at >= 0; at = indexOf(pdf, STREAM, at + 1)) {
        if (Thread.currentThread().isInterrupted()) {
          // The caller has given up on this file; its answer no longer matters.
          return false;
        }
        int data = dataStart(pdf, at);
        int dictionaryEnd = dictionaryEnd(pdf, at);
        if (data < 0 || dictionaryEnd < 0) {
          continue;
        }
        int dictionaryStart = dictionaryStart(pdf, dictionaryEnd);
        List<String> filters =
            dictionaryStart < 0 ? List.of() : Filters.of(pdf, dictionaryStart, dictionaryEnd);
        countStream(pdf, data, filters, counter);
      }
      return false;
    } catch (OverBudget e) {
      return true;
    }
  }

  private static void countStream(byte[] pdf, int data, List<String> filters, Counter counter) {
    if (!filters.isEmpty() && filters.get(0).equals("FlateDecode")) {
      counter.take(decode(pdf, data, filters, counter));
      return;
    }
    long raw = rawLength(pdf, data);
    long declared =
        filters.isEmpty() || !Stage.known(filters.get(0))
            ? raw
            : decode(pdf, data, filters, counter);
    long asFlate = decode(pdf, data, List.of("FlateDecode"), counter);
    counter.take(Math.max(declared, asFlate));
  }

  /**
   * Decodes the chain over the data, counting each stage's output into a trial count that the
   * caller takes. Stops the whole scan once the running total plus this trial passes the budget.
   */
  private static long decode(byte[] pdf, int data, List<String> filters, Counter counter) {
    Trial trial = new Trial(counter);
    InputStream in = new ByteArrayInputStream(pdf, data, pdf.length - data);
    try {
      for (String filter : filters) {
        if (!Stage.known(filter)) {
          break;
        }
        in = new CountingStream(Stage.open(filter, in), trial);
      }
      byte[] buffer = new byte[BUFFER];
      while (in.read(buffer) >= 0 && !Thread.currentThread().isInterrupted()) {
        // Reading is the work; the counting stream adds up what each stage produced.
      }
    } catch (OverBudget e) {
      throw e;
    } catch (IOException | RuntimeException e) {
      // Hostile bytes may break a decoder in any way; that ends this stream, and what decoded so
      // far still counts.
    }
    return trial.count;
  }

  private static long rawLength(byte[] pdf, int data) {
    int end = indexOf(pdf, ENDSTREAM, data);
    return (end < 0 ? pdf.length : end) - data;
  }

  /** The first data byte after {@code stream} and its end of line, or -1 when not a keyword. */
  private static int dataStart(byte[] pdf, int at) {
    int after = at + STREAM.length;
    if (after >= pdf.length) {
      return -1;
    }
    if (pdf[after] == '\r') {
      return after + 1 < pdf.length && pdf[after + 1] == '\n' ? after + 2 : after + 1;
    }
    return pdf[after] == '\n' ? after + 1 : -1;
  }

  /** Index just after the {@code >>} that precedes {@code stream}, or -1 if there is none. */
  private static int dictionaryEnd(byte[] pdf, int at) {
    int i = at - 1;
    while (i >= 0 && isWhitespace(pdf[i])) {
      i--;
    }
    return i >= 1 && pdf[i] == '>' && pdf[i - 1] == '>' ? i + 1 : -1;
  }

  /** Index of the {@code <<} that opens the dictionary ending at {@code end}, or -1. */
  private static int dictionaryStart(byte[] pdf, int end) {
    int depth = 0;
    for (int i = end - 1; i >= 1; i--) {
      if (pdf[i] == '>' && pdf[i - 1] == '>') {
        depth++;
        i--;
      } else if (pdf[i] == '<' && pdf[i - 1] == '<') {
        depth--;
        i--;
        if (depth == 0) {
          return i;
        }
      }
    }
    return -1;
  }

  static boolean isWhitespace(byte b) {
    return b == ' ' || b == '\n' || b == '\r' || b == '\t' || b == '\f' || b == 0;
  }

  static boolean isDelimiter(byte b) {
    return "()<>[]{}/%".indexOf(b) >= 0;
  }

  private static int indexOf(byte[] haystack, byte[] needle, int from) {
    outer:
    for (int i = Math.max(from, 0); i <= haystack.length - needle.length; i++) {
      for (int j = 0; j < needle.length; j++) {
        if (haystack[i + j] != needle[j]) {
          continue outer;
        }
      }
      return i;
    }
    return -1;
  }

  private static byte[] ascii(String text) {
    return text.getBytes(StandardCharsets.US_ASCII);
  }

  /** Reads the top-level {@code /Filter} of a dictionary: names in order, with abbreviations. */
  private static final class Filters {

    private final byte[] pdf;
    private final int end;
    private int at;

    private Filters(byte[] pdf, int start, int end) {
      this.pdf = pdf;
      this.at = start + 2;
      this.end = end - 2;
    }

    static List<String> of(byte[] pdf, int start, int end) {
      return new Filters(pdf, start, end).read();
    }

    // An unreadable value yields a name no stage knows, which the caller treats conservatively.
    private List<String> read() {
      int depth = 0;
      while (at < end) {
        byte b = pdf[at];
        if (b == '/' && depth == 0) {
          String key = name();
          if (key.equals("Filter")) {
            return value();
          }
          skipValue();
        } else if (b == '(') {
          skipString();
        } else if (b == '%') {
          skipComment();
        } else if (b == '<' && next() == '<' || b == '[') {
          depth++;
          at += b == '[' ? 1 : 2;
        } else if (b == '>' && next() == '>' || b == ']') {
          depth--;
          at += b == ']' ? 1 : 2;
        } else {
          at++;
        }
      }
      return List.of();
    }

    private List<String> value() {
      skipWhitespace();
      if (at < end && pdf[at] == '/') {
        return List.of(canonical(name()));
      }
      if (at < end && pdf[at] == '[') {
        at++;
        List<String> names = new ArrayList<>();
        while (true) {
          skipWhitespace();
          if (at >= end) {
            return List.of("unreadable");
          }
          if (pdf[at] == ']') {
            return names;
          }
          if (pdf[at] != '/') {
            names.add("unreadable");
            return names;
          }
          names.add(canonical(name()));
        }
      }
      return List.of("unreadable");
    }

    // Skips one value at depth 0 so its contents are not read as keys.
    private void skipValue() {
      skipWhitespace();
      if (at >= end) {
        return;
      }
      byte b = pdf[at];
      if (b == '/') {
        name();
      } else if (b == '(') {
        skipString();
      } else if (b == '[' || b == '<' && next() == '<') {
        skipNested();
      } else if (b == '<') {
        while (at < end && pdf[at] != '>') {
          at++;
        }
        at++;
      } else {
        while (at < end && !isWhitespace(pdf[at]) && !isDelimiter(pdf[at])) {
          at++;
        }
        // An indirect reference "n g R" continues after the first number.
        int mark = at;
        skipWhitespace();
        int afterFirst = at;
        while (at < end && Character.isDigit(pdf[at])) {
          at++;
        }
        skipWhitespace();
        if (at > afterFirst && at < end && pdf[at] == 'R') {
          at++;
        } else {
          at = mark;
        }
      }
    }

    private void skipNested() {
      int depth = 0;
      do {
        byte b = pdf[at];
        if (b == '(') {
          skipString();
          continue;
        }
        if (b == '[') {
          depth++;
        } else if (b == ']') {
          depth--;
        } else if (b == '<' && next() == '<') {
          depth++;
          at++;
        } else if (b == '>' && next() == '>') {
          depth--;
          at++;
        }
        at++;
      } while (at < end && depth > 0);
    }

    private String name() {
      at++;
      StringBuilder out = new StringBuilder();
      while (at < end && !isWhitespace(pdf[at]) && !isDelimiter(pdf[at])) {
        if (pdf[at] == '#' && at + 2 < end) {
          int hex = Character.digit(pdf[at + 1], 16) * 16 + Character.digit(pdf[at + 2], 16);
          if (hex >= 0) {
            out.append((char) hex);
            at += 3;
            continue;
          }
        }
        out.append((char) pdf[at]);
        at++;
      }
      return out.toString();
    }

    private void skipString() {
      int depth = 0;
      while (at < end) {
        byte b = pdf[at++];
        if (b == '\\') {
          at++;
        } else if (b == '(') {
          depth++;
        } else if (b == ')' && --depth == 0) {
          return;
        }
      }
    }

    private void skipComment() {
      while (at < end && pdf[at] != '\n' && pdf[at] != '\r') {
        at++;
      }
    }

    private void skipWhitespace() {
      while (at < end && isWhitespace(pdf[at])) {
        at++;
      }
    }

    private byte next() {
      return at + 1 < end ? pdf[at + 1] : 0;
    }

    private static String canonical(String name) {
      return switch (name) {
        case "Fl" -> "FlateDecode";
        case "AHx" -> "ASCIIHexDecode";
        case "A85" -> "ASCII85Decode";
        case "RL" -> "RunLengthDecode";
        case "LZW" -> "LZWDecode";
        default -> name;
      };
    }
  }

  /** The decoders the scan runs. Each stops at its own end marker. */
  private static final class Stage {

    private Stage() {}

    static boolean known(String filter) {
      return switch (filter) {
        case "FlateDecode", "ASCIIHexDecode", "ASCII85Decode", "RunLengthDecode", "LZWDecode" ->
            true;
        default -> false;
      };
    }

    static InputStream open(String filter, InputStream in) throws IOException {
      return switch (filter) {
        case "FlateDecode" -> flate(in);
        case "ASCIIHexDecode" -> new AsciiHexStream(in);
        case "ASCII85Decode" -> new Ascii85Stream(in);
        case "RunLengthDecode" -> new RunLengthStream(in);
        case "LZWDecode" -> new LzwStream(in);
        default -> throw new IllegalArgumentException("unknown filter");
      };
    }

    // PDF writers use zlib framing; some omit it, and parsers accept raw deflate too.
    private static InputStream flate(InputStream in) throws IOException {
      in = in.markSupported() ? in : new BufferedInputStream(in);
      in.mark(2);
      int first = in.read();
      int second = in.read();
      in.reset();
      boolean zlib =
          first >= 0 && second >= 0 && (first & 0x0F) == 8 && (first * 256 + second) % 31 == 0;
      return new InflaterInputStream(in, new Inflater(!zlib), BUFFER);
    }
  }

  /** The running total for the whole file. */
  private static final class Counter {
    private final long budget;
    private long total;

    Counter(long budget) {
      this.budget = budget;
    }

    void take(long bytes) {
      total += bytes;
      if (total > budget) {
        throw new OverBudget();
      }
    }
  }

  /** What one decode attempt has produced; it stops the scan once the file total would pass. */
  private static final class Trial {
    private final Counter counter;
    private long count;

    Trial(Counter counter) {
      this.counter = counter;
    }

    void add(long bytes) {
      count += bytes;
      if (counter.total + count > counter.budget) {
        throw new OverBudget();
      }
    }
  }

  private static final class OverBudget extends RuntimeException {
    private static final long serialVersionUID = 1L;

    OverBudget() {
      super(null, null, false, false);
    }
  }

  /** Counts what a stage produces. */
  private static final class CountingStream extends InputStream {
    private final InputStream in;
    private final Trial trial;

    CountingStream(InputStream in, Trial trial) {
      this.in = in;
      this.trial = trial;
    }

    @Override
    public int read() throws IOException {
      int b = in.read();
      if (b >= 0) {
        trial.add(1);
      }
      return b;
    }

    @Override
    public int read(byte[] buffer, int offset, int length) throws IOException {
      int n = in.read(buffer, offset, length);
      if (n > 0) {
        trial.add(n);
      }
      return n;
    }
  }

  /** Byte-at-a-time decoder base; subclasses fill a small pending buffer. */
  private abstract static class ByteDecoder extends InputStream {
    final InputStream in;
    final byte[] pending = new byte[4096];
    int pendingStart;
    int pendingEnd;
    boolean done;

    ByteDecoder(InputStream in) {
      this.in = in;
    }

    /** Puts more decoded bytes in {@link #pending}, or sets {@link #done}. */
    abstract void fill() throws IOException;

    @Override
    public int read() throws IOException {
      byte[] one = new byte[1];
      return read(one, 0, 1) < 0 ? -1 : one[0] & 0xFF;
    }

    @Override
    public int read(byte[] buffer, int offset, int length) throws IOException {
      while (pendingStart == pendingEnd) {
        if (done) {
          return -1;
        }
        pendingStart = 0;
        pendingEnd = 0;
        fill();
      }
      int n = Math.min(length, pendingEnd - pendingStart);
      System.arraycopy(pending, pendingStart, buffer, offset, n);
      pendingStart += n;
      return n;
    }

    void emit(int b) {
      pending[pendingEnd++] = (byte) b;
    }
  }

  private static final class AsciiHexStream extends ByteDecoder {
    AsciiHexStream(InputStream in) {
      super(in);
    }

    @Override
    void fill() throws IOException {
      int high = -1;
      while (pendingEnd < pending.length) {
        int c = in.read();
        if (c < 0 || c == '>') {
          if (high >= 0) {
            emit(high << 4);
          }
          done = true;
          return;
        }
        int digit = Character.digit(c, 16);
        if (digit < 0) {
          continue;
        }
        if (high < 0) {
          high = digit;
        } else {
          emit(high << 4 | digit);
          high = -1;
        }
      }
    }
  }

  private static final class Ascii85Stream extends ByteDecoder {
    Ascii85Stream(InputStream in) {
      super(in);
    }

    @Override
    void fill() throws IOException {
      long group = 0;
      int count = 0;
      while (pendingEnd < pending.length - 4) {
        int c = in.read();
        if (c < 0 || c == '~') {
          if (count > 1) {
            for (int i = count; i < 5; i++) {
              group = group * 85 + 84;
            }
            for (int i = 0; i < count - 1; i++) {
              emit((int) (group >>> (24 - 8 * i)));
            }
          }
          done = true;
          return;
        }
        if (c == 'z' && count == 0) {
          emit(0);
          emit(0);
          emit(0);
          emit(0);
        } else if (c >= '!' && c <= 'u') {
          group = group * 85 + (c - '!');
          if (++count == 5) {
            emit((int) (group >>> 24));
            emit((int) (group >>> 16));
            emit((int) (group >>> 8));
            emit((int) group);
            group = 0;
            count = 0;
          }
        }
      }
    }
  }

  private static final class RunLengthStream extends ByteDecoder {
    RunLengthStream(InputStream in) {
      super(in);
    }

    @Override
    void fill() throws IOException {
      int length = in.read();
      if (length < 0 || length == 128) {
        done = true;
        return;
      }
      if (length < 128) {
        for (int i = 0; i <= length; i++) {
          int b = in.read();
          if (b < 0) {
            done = true;
            return;
          }
          emit(b);
        }
      } else {
        int b = in.read();
        if (b < 0) {
          done = true;
          return;
        }
        for (int i = 0; i < 257 - length; i++) {
          emit(b);
        }
      }
    }
  }

  /** LZW as PDF uses it: 9 to 12 bit codes, clear 256, end 257, early change 1. */
  private static final class LzwStream extends ByteDecoder {
    private static final int CLEAR = 256;
    private static final int END = 257;
    private static final int MAX_CODES = 4096;

    private final int[] prefix = new int[MAX_CODES];
    private final byte[] last = new byte[MAX_CODES];
    private final int[] length = new int[MAX_CODES];
    private final byte[] scratch = new byte[MAX_CODES];
    private int next = 258;
    private int width = 9;
    private int previous = -1;
    private long bits;
    private int bitCount;

    LzwStream(InputStream in) {
      super(in);
      for (int i = 0; i < 256; i++) {
        last[i] = (byte) i;
        length[i] = 1;
        prefix[i] = -1;
      }
    }

    @Override
    void fill() throws IOException {
      int code = readCode();
      if (code < 0 || code == END) {
        done = true;
        return;
      }
      if (code == CLEAR) {
        next = 258;
        width = 9;
        previous = -1;
        return;
      }
      if (previous < 0) {
        if (code > 255) {
          done = true;
          return;
        }
        emit(code);
        previous = code;
        return;
      }
      if (code > next || next >= MAX_CODES && code == next) {
        done = true;
        return;
      }
      int first = firstByte(code == next ? previous : code);
      if (next < MAX_CODES) {
        prefix[next] = previous;
        last[next] = (byte) first;
        length[next] = length[previous] + 1;
        next++;
        if (next + 1 >= 1 << width && width < 12) {
          width++;
        }
      }
      write(code);
      previous = code;
    }

    private int firstByte(int code) {
      int c = code;
      while (prefix[c] >= 0) {
        c = prefix[c];
      }
      return last[c] & 0xFF;
    }

    private void write(int code) {
      int n = length[code];
      for (int i = n - 1, c = code; i >= 0; i--, c = prefix[c]) {
        scratch[i] = last[c];
      }
      for (int i = 0; i < n; i++) {
        emit(scratch[i]);
      }
    }

    private int readCode() throws IOException {
      while (bitCount < width) {
        int b = in.read();
        if (b < 0) {
          return -1;
        }
        bits = bits << 8 | b;
        bitCount += 8;
      }
      int code = (int) (bits >>> (bitCount - width)) & ((1 << width) - 1);
      bitCount -= width;
      return code;
    }
  }
}
