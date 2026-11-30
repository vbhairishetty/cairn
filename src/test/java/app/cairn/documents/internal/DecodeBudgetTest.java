package app.cairn.documents.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import java.util.zip.Deflater;
import java.util.zip.DeflaterOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class DecodeBudgetTest {

  private static final int BUDGET = 100_000;

  @Test
  void streamThatDecodesToExactlyTheBudgetIsWithinIt() {
    byte[] pdf = pdf(stream("/Filter /FlateDecode", deflate(zeros(BUDGET))));

    assertThat(DecodeBudget.exceeds(pdf, BUDGET)).isFalse();
  }

  @Test
  void streamThatDecodesToOneByteMoreThanTheBudgetIsOverIt() {
    byte[] pdf = pdf(stream("/Filter /FlateDecode", deflate(zeros(BUDGET + 1))));

    assertThat(DecodeBudget.exceeds(pdf, BUDGET)).isTrue();
  }

  @Test
  void decodedSizesOfAllStreamsAreSummed() {
    byte[] half = deflate(zeros(BUDGET / 2 + 1));
    byte[] pdf = pdf(stream("/Filter /FlateDecode", half), stream("/Filter /FlateDecode", half));

    assertThat(DecodeBudget.exceeds(pdf, BUDGET)).isTrue();
  }

  @Test
  void flateObjectStreamIsCounted() {
    byte[] pdf =
        pdf(stream("/Type /ObjStm /N 1 /First 4 /Filter /FlateDecode", deflate(zeros(BUDGET + 1))));

    assertThat(DecodeBudget.exceeds(pdf, BUDGET)).isTrue();
  }

  @Test
  void streamWithoutALengthIsDecodedToItsEnd() {
    byte[] pdf = pdf(streamWithoutLength("/Filter /FlateDecode", deflate(zeros(BUDGET + 1))));

    assertThat(DecodeBudget.exceeds(pdf, BUDGET)).isTrue();
  }

  @Test
  void lengthThatUnderstatesTheDataDoesNotHideIt() {
    byte[] pdf = pdf(streamWithLength("/Filter /FlateDecode", deflate(zeros(BUDGET + 1)), 10));

    assertThat(DecodeBudget.exceeds(pdf, BUDGET)).isTrue();
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "/Filter [/FlateDecode /FlateDecode]",
        "/Filter [ /Fl /Fl ]",
        "/Filter[/FlateDecode/FlateDecode]",
        "/DecodeParms [null null] /Filter [/FlateDecode /FlateDecode]"
      })
  void nestedFilterArraysAreDecodedStageByStage(String filter) {
    byte[] pdf = pdf(stream(filter, deflate(deflate(zeros(BUDGET + 1)))));

    assertThat(DecodeBudget.exceeds(pdf, BUDGET)).isTrue();
  }

  @Test
  void hexEncodedFlateIsDecodedThroughBothStages() {
    byte[] hex =
        (HexFormat.of().formatHex(deflate(zeros(BUDGET + 1))) + ">")
            .getBytes(StandardCharsets.US_ASCII);
    byte[] pdf = pdf(stream("/Filter [/ASCIIHexDecode /FlateDecode]", hex));

    assertThat(DecodeBudget.exceeds(pdf, BUDGET)).isTrue();
  }

  @Test
  void escapedFilterNameIsRecognised() {
    byte[] pdf = pdf(stream("/Fil#74er /Fl#61teDecode", deflate(zeros(BUDGET + 1))));

    assertThat(DecodeBudget.exceeds(pdf, BUDGET)).isTrue();
  }

  @Test
  void flateDataBehindAnotherDeclaredFilterIsStillCounted() {
    byte[] pdf = pdf(stream("/Filter /DCTDecode", deflate(zeros(BUDGET + 1))));

    assertThat(DecodeBudget.exceeds(pdf, BUDGET)).isTrue();
  }

  @Test
  void runLengthStreamIsDecoded() {
    // Each pair (129, 0) repeats a zero 128 times.
    byte[] data = new byte[2 * (BUDGET / 128 + 1) + 1];
    for (int i = 0; i + 1 < data.length; i += 2) {
      data[i] = (byte) 129;
    }
    data[data.length - 1] = (byte) 128;
    byte[] pdf = pdf(stream("/Filter /RunLengthDecode", data));

    assertThat(DecodeBudget.exceeds(pdf, BUDGET)).isTrue();
  }

  @Test
  void lzwStreamIsDecoded() {
    byte[] pdf = pdf(stream("/Filter /LZWDecode", lzwOfZeros(BUDGET + 1)));

    assertThat(DecodeBudget.exceeds(pdf, BUDGET)).isTrue();
  }

  @Test
  void nonFlateStreamCountsItsRawLength() {
    byte[] pdf = pdf(stream("/Filter /DCTDecode", ascii("x".repeat(BUDGET + 1))));

    assertThat(DecodeBudget.exceeds(pdf, BUDGET)).isTrue();
  }

  @Test
  void smallNonFlateStreamIsWithinTheBudget() {
    byte[] pdf = pdf(stream("/Filter /DCTDecode", ascii("x".repeat(1000))));

    assertThat(DecodeBudget.exceeds(pdf, BUDGET)).isFalse();
  }

  @Test
  void corruptFlateDataStopsThatStreamWithoutFailing() {
    byte[] pdf = pdf(stream("/Filter /FlateDecode", ascii("not deflate data at all")));

    assertThat(DecodeBudget.exceeds(pdf, BUDGET)).isFalse();
  }

  @Test
  void fileWithoutStreamsIsWithinTheBudget() {
    assertThat(DecodeBudget.exceeds(pdf(), BUDGET)).isFalse();
  }

  // Helpers build PDF-shaped bytes; the scanner reads only stream objects.

  private static byte[] pdf(byte[]... objects) {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    out.writeBytes(ascii("%PDF-1.7\n1 0 obj\n<< /Type /Catalog >>\nendobj\n"));
    int number = 2;
    for (byte[] object : objects) {
      out.writeBytes(ascii(number++ + " 0 obj\n"));
      out.writeBytes(object);
      out.writeBytes(ascii("\nendobj\n"));
    }
    out.writeBytes(ascii("trailer\n<< /Root 1 0 R >>\n%%EOF\n"));
    return out.toByteArray();
  }

  private static byte[] stream(String entries, byte[] data) {
    return streamWithLength(entries, data, data.length);
  }

  private static byte[] streamWithLength(String entries, byte[] data, int length) {
    return streamBytes("<< " + entries + " /Length " + length + " >>", data);
  }

  private static byte[] streamWithoutLength(String entries, byte[] data) {
    return streamBytes("<< " + entries + " >>", data);
  }

  private static byte[] streamBytes(String dictionary, byte[] data) {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    out.writeBytes(ascii(dictionary + "\nstream\r\n"));
    out.writeBytes(data);
    out.writeBytes(ascii("\nendstream"));
    return out.toByteArray();
  }

  private static byte[] deflate(byte[] bytes) {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    try (DeflaterOutputStream deflater =
        new DeflaterOutputStream(out, new Deflater(Deflater.BEST_COMPRESSION))) {
      deflater.write(bytes);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
    return out.toByteArray();
  }

  private static byte[] zeros(int count) {
    return new byte[count];
  }

  private static byte[] ascii(String text) {
    return text.getBytes(StandardCharsets.US_ASCII);
  }

  /** LZW with 9-bit codes only: a clear code every 250 codes keeps the table small. */
  private static byte[] lzwOfZeros(int count) {
    BitWriter bits = new BitWriter();
    int written = 0;
    while (written < count) {
      bits.write(256, 9);
      // Code 0 then 258, 259, ...: each new code is one zero longer than the last.
      bits.write(0, 9);
      written++;
      int next = 258;
      int length = 1;
      while (written < count && next < 500) {
        bits.write(next, 9);
        length++;
        written += length;
        next++;
      }
    }
    bits.write(257, 9);
    return bits.toByteArray();
  }

  private static final class BitWriter {
    private final ByteArrayOutputStream out = new ByteArrayOutputStream();
    private int buffer;
    private int filled;

    void write(int code, int width) {
      for (int bit = width - 1; bit >= 0; bit--) {
        buffer = (buffer << 1) | ((code >> bit) & 1);
        filled++;
        if (filled == 8) {
          out.write(buffer);
          buffer = 0;
          filled = 0;
        }
      }
    }

    byte[] toByteArray() {
      if (filled > 0) {
        out.write(buffer << (8 - filled));
      }
      return out.toByteArray();
    }
  }
}
