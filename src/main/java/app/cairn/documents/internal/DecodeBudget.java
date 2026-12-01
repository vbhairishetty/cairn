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
 * Counts how many bytes the streams of a PDF decode to and stops as soon as the total passes a
 * budget. Nothing decoded is kept. Pure logic over the file's bytes, run as a fast first filter
 * before the inspector process; the process's heap limit is the real boundary, so nothing relies on
 * this scan alone.
 *
 * <p>One forward pass reads the file as PDF tokens outside stream data: comments, literal and hex
 * strings are skipped and dictionaries are matched with a stack, so the work is linear in the file
 * size. A {@code stream} keyword (after a dictionary, any whitespace or comments, or on its own)
 * starts a stream; its data begins after optional spaces or tabs and one end of line. Its filter
 * chain is the last {@code /Filter} key of the dictionary, as in PDFBox, and is decoded stage by
 * stage (FlateDecode, ASCIIHexDecode, ASCII85Decode, RunLengthDecode, LZWDecode); the output of
 * every stage counts. Each decoder stops at its own end marker, so neither {@code /Length} nor a
 * stray {@code endstream} can hide data. A chain that starts with any other filter (images, Crypt,
 * an indirect or unreadable {@code /Filter}, no dictionary) counts the stream's raw length, and
 * data with a zlib header is also tried as Flate. The pass then resumes after the next {@code
 * endstream}.
 */
final class DecodeBudget {

  private static final byte[] STREAM = ascii("stream");
  private static final byte[] ENDSTREAM = ascii("endstream");
  private static final int BUFFER = 64 * 1024;
  // Deeper nesting than this is not seen in real files; extra openers are ignored.
  private static final int MAX_DEPTH = 256;
  private static final int MAX_STRING = 64 * 1024;

  private DecodeBudget() {}

  /** Returns true when the decoded streams of {@code pdf} add up to more than {@code budget}. */
  static boolean exceeds(byte[] pdf, long budget) {
    Counter counter = new Counter(budget);
    try {
      scan(pdf, counter);
      return false;
    } catch (OverBudget e) {
      return true;
    }
  }

  private static void scan(byte[] pdf, Counter counter) {
    int[] openers = new int[MAX_DEPTH];
    int depth = 0;
    int at = 0;
    while (at < pdf.length) {
      if (Thread.currentThread().isInterrupted()) {
        // The caller has given up on this file; its answer no longer matters.
        return;
      }
      byte b = pdf[at];
      if (b == '%') {
        at = afterComment(pdf, at);
      } else if (b == '(') {
        at = afterLiteralString(pdf, at);
      } else if (b == '<' && byteAt(pdf, at + 1) == '<') {
        if (depth < MAX_DEPTH) {
          openers[depth++] = at;
        }
        at += 2;
      } else if (b == '<') {
        at = afterHexString(pdf, at);
      } else if (b == '>' && byteAt(pdf, at + 1) == '>') {
        int opener = depth > 0 ? openers[--depth] : -1;
        at += 2;
        int keyword = afterWhitespaceAndComments(pdf, at);
        if (isStreamKeyword(pdf, keyword)) {
          List<String> filters = opener < 0 ? List.of() : Filters.of(pdf, opener, at);
          at = countStreamAt(pdf, keyword, filters, counter);
          depth = 0;
        }
      } else if (isStreamKeyword(pdf, at) && (at == 0 || !isRegular(pdf[at - 1]))) {
        at = countStreamAt(pdf, at, List.of(), counter);
        depth = 0;
      } else {
        at++;
      }
    }
  }

  /** Counts the stream whose keyword starts at {@code keyword}; returns where the scan resumes. */
  private static int countStreamAt(byte[] pdf, int keyword, List<String> filters, Counter counter) {
    int data = dataStart(pdf, keyword);
    countStream(pdf, data, filters, counter);
    int end = indexOf(pdf, ENDSTREAM, data);
    return end < 0 ? pdf.length : end + ENDSTREAM.length;
  }

  private static void countStream(byte[] pdf, int data, List<String> filters, Counter counter) {
    if (!filters.isEmpty() && filters.get(0).equals("FlateDecode")) {
      counter.take(decode(pdf, data, filters, counter));
      return;
    }
    long declared =
        filters.isEmpty() || !Stage.known(filters.get(0))
            ? rawLength(pdf, data)
            : decode(pdf, data, filters, counter);
    long asFlate =
        hasZlibHeader(pdf, data) ? decode(pdf, data, List.of("FlateDecode"), counter) : 0;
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
    return (long) (end < 0 ? pdf.length : end) - data;
  }

  /** PDFBox allows spaces or tabs after the keyword, then CR LF, LF or CR. */
  private static int dataStart(byte[] pdf, int keyword) {
    int at = keyword + STREAM.length;
    while (at < pdf.length && (pdf[at] == ' ' || pdf[at] == '\t')) {
      at++;
    }
    if (at < pdf.length && pdf[at] == '\r') {
      at++;
    }
    if (at < pdf.length && pdf[at] == '\n') {
      at++;
    }
    return at;
  }

  private static boolean isStreamKeyword(byte[] pdf, int at) {
    if (at < 0 || at + STREAM.length > pdf.length) {
      return false;
    }
    for (int i = 0; i < STREAM.length; i++) {
      if (pdf[at + i] != STREAM[i]) {
        return false;
      }
    }
    int after = at + STREAM.length;
    return after == pdf.length || isWhitespace(pdf[after]);
  }

  private static boolean hasZlibHeader(byte[] pdf, int data) {
    if (data + 1 >= pdf.length) {
      return false;
    }
    int first = pdf[data] & 0xFF;
    int second = pdf[data + 1] & 0xFF;
    return (first & 0x0F) == 8 && (first * 256 + second) % 31 == 0;
  }

  private static int afterWhitespaceAndComments(byte[] pdf, int at) {
    int i = at;
    while (i < pdf.length) {
      if (isWhitespace(pdf[i])) {
        i++;
      } else if (pdf[i] == '%') {
        i = afterComment(pdf, i);
      } else {
        return i;
      }
    }
    return i;
  }

  private static int afterComment(byte[] pdf, int at) {
    int i = at;
    while (i < pdf.length && pdf[i] != '\n' && pdf[i] != '\r') {
      i++;
    }
    return i;
  }

  // A string that never closes within MAX_STRING is treated as a stray byte, so one unbalanced
  // parenthesis cannot make the scan skip the rest of the file.
  private static int afterLiteralString(byte[] pdf, int at) {
    int depth = 0;
    int i = at;
    int limit = (int) Math.min(pdf.length, (long) at + MAX_STRING);
    while (i < limit) {
      byte b = pdf[i++];
      if (b == '\\') {
        i++;
      } else if (b == '(') {
        depth++;
      } else if (b == ')' && --depth == 0) {
        return i;
      }
    }
    return at + 1;
  }

  // Only hex digits and whitespace may sit inside a hex string; anything else means it was not one.
  private static int afterHexString(byte[] pdf, int at) {
    for (int i = at + 1; i < pdf.length; i++) {
      if (pdf[i] == '>') {
        return i + 1;
      }
      if (!isWhitespace(pdf[i]) && Character.digit(pdf[i], 16) < 0) {
        return at + 1;
      }
    }
    return at + 1;
  }

  private static byte byteAt(byte[] pdf, int at) {
    return at < pdf.length ? pdf[at] : 0;
  }

  static boolean isWhitespace(byte b) {
    return b == ' ' || b == '\n' || b == '\r' || b == '\t' || b == '\f' || b == 0;
  }

  static boolean isDelimiter(byte b) {
    return "()<>[]{}/%".indexOf(b) >= 0;
  }

  private static boolean isRegular(byte b) {
    return !isWhitespace(b) && !isDelimiter(b);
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
      List<String> last = List.of();
      int depth = 0;
      while (at < end) {
        byte b = pdf[at];
        if (b == '/' && depth == 0) {
          String key = name();
          if (key.equals("Filter")) {
            // PDFBox keeps the last of duplicate keys.
            last = value();
          } else {
            skipValue();
          }
        } else if (b == '(') {
          skipString();
        } else if (b == '%') {
          skipComment();
        } else if ((b == '<' && next() == '<') || b == '[') {
          depth++;
          at += b == '[' ? 1 : 2;
        } else if ((b == '>' && next() == '>') || b == ']') {
          depth--;
          at += b == ']' ? 1 : 2;
        } else {
          at++;
        }
      }
      return last;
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
      } else if (b == '[' || (b == '<' && next() == '<')) {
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

  /**
   * Hex digits up to {@code >}. Data written without that end marker stops at the first byte that
   * is neither a hex digit nor whitespace (the {@code endstream} after it), and a lone digit read
   * just before such a byte is dropped as not part of the data.
   */
  private static final class AsciiHexStream extends ByteDecoder {
    private int high = -1;

    AsciiHexStream(InputStream in) {
      super(in);
    }

    @Override
    void fill() throws IOException {
      while (pendingEnd < pending.length) {
        int c = in.read();
        if (c == '>') {
          if (high >= 0) {
            emit(high << 4);
          }
          done = true;
          return;
        }
        int digit = c < 0 ? -1 : Character.digit(c, 16);
        if (digit < 0) {
          if (c >= 0 && DecodeBudget.isWhitespace((byte) c)) {
            continue;
          }
          done = true;
          return;
        }
        if (high < 0) {
          high = digit;
        } else {
          emit((high << 4) | digit);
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
      if (code > next || (next >= MAX_CODES && code == next)) {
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
