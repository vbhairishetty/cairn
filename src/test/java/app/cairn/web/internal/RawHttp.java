package app.cairn.web.internal;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Sends hand-written HTTP/1.1 requests over a socket, so a test controls the request line and the
 * Host header exactly (java.net.http will not let a test set Host).
 */
final class RawHttp {

  /** A parsed response. Header names are lower case; a repeated header keeps its last value. */
  record Response(int status, Map<String, String> headers, String body) {}

  /** What a streamed request got back and how much of the body the client managed to write. */
  record Streamed(Response response, long bytesWritten) {}

  private RawHttp() {}

  /**
   * Sends the headers, then streams {@code chunks} chunks of {@code chunkBytes} bytes as the body
   * while a second thread reads the answer. Stops writing when the server closes the connection.
   */
  static Streamed stream(int port, String head, int chunkBytes, int chunks)
      throws IOException, InterruptedException {
    ByteArrayOutputStream received = new ByteArrayOutputStream();
    try (Socket socket = new Socket(InetAddress.getLoopbackAddress(), port)) {
      socket.setSoTimeout(30_000);
      Thread reader =
          new Thread(() -> {
            byte[] buffer = new byte[4096];
            try {
              int read;
              while ((read = socket.getInputStream().read(buffer)) != -1) {
                synchronized (received) {
                  received.write(buffer, 0, read);
                }
              }
            } catch (IOException e) {
              // The server closed or reset the connection; what arrived is enough.
            }
          });
      reader.start();
      long written = 0;
      try {
        socket.getOutputStream().write(head.getBytes(StandardCharsets.ISO_8859_1));
        byte[] chunk = new byte[chunkBytes];
        Arrays.fill(chunk, (byte) 'a');
        for (int i = 0; i < chunks; i++) {
          socket.getOutputStream().write(chunk);
          socket.getOutputStream().flush();
          written += chunkBytes;
        }
      } catch (IOException e) {
        // The server stopped reading and closed the connection.
      }
      reader.join(10_000);
      synchronized (received) {
        return new Streamed(parse(received.toString(StandardCharsets.UTF_8)), written);
      }
    }
  }

  static Response send(int port, String request) throws IOException {
    try (Socket socket = new Socket(InetAddress.getLoopbackAddress(), port)) {
      socket.setSoTimeout(15_000);
      socket.getOutputStream().write(request.getBytes(StandardCharsets.ISO_8859_1));
      socket.getOutputStream().flush();
      ByteArrayOutputStream all = new ByteArrayOutputStream();
      byte[] buffer = new byte[4096];
      int read;
      while ((read = socket.getInputStream().read(buffer)) != -1) {
        all.write(buffer, 0, read);
      }
      return parse(all.toString(StandardCharsets.UTF_8));
    }
  }

  /** A request that the server closes after answering. Each line ends with CRLF. */
  static String request(String requestLine, String... headerLines) {
    StringBuilder request = new StringBuilder(requestLine).append("\r\n");
    for (String line : headerLines) {
      request.append(line).append("\r\n");
    }
    return request.append("Connection: close\r\n\r\n").toString();
  }

  /** A request head with no body and no Connection header, for a body streamed afterwards. */
  static String head(String requestLine, String... headerLines) {
    StringBuilder head = new StringBuilder(requestLine).append("\r\n");
    for (String line : headerLines) {
      head.append(line).append("\r\n");
    }
    return head.append("\r\n").toString();
  }

  private static Response parse(String raw) {
    int split = raw.indexOf("\r\n\r\n");
    String head = split < 0 ? raw : raw.substring(0, split);
    String body = split < 0 ? "" : raw.substring(split + 4);
    String[] lines = head.split("\r\n");
    int status = Integer.parseInt(lines[0].split(" ", 3)[1]);
    Map<String, String> headers = new LinkedHashMap<>();
    for (int i = 1; i < lines.length; i++) {
      int colon = lines[i].indexOf(':');
      headers.put(
          lines[i].substring(0, colon).toLowerCase(Locale.ROOT),
          lines[i].substring(colon + 1).trim());
    }
    if ("chunked".equalsIgnoreCase(headers.get("transfer-encoding"))) {
      body = dechunk(body);
    }
    return new Response(status, headers, body);
  }

  private static String dechunk(String chunked) {
    StringBuilder out = new StringBuilder();
    int at = 0;
    while (at < chunked.length()) {
      int eol = chunked.indexOf("\r\n", at);
      int size = Integer.parseInt(chunked.substring(at, eol).split(";")[0].trim(), 16);
      if (size == 0) {
        break;
      }
      out.append(chunked, eol + 2, eol + 2 + size);
      at = eol + 2 + size + 2;
    }
    return out.toString();
  }
}
