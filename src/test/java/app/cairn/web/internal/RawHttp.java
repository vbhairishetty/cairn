package app.cairn.web.internal;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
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

  private RawHttp() {}

  /**
   * Sends only the request head and never any body bytes, then reads the answer with a socket read
   * timeout. A server that answers before reading the body replies at once; one that waits for the
   * declared body gets no bytes and the read times out with a {@code SocketTimeoutException}.
   */
  static Response sendHeadOnly(int port, String head, int timeoutMillis) throws IOException {
    try (Socket socket = new Socket(InetAddress.getLoopbackAddress(), port)) {
      socket.setSoTimeout(timeoutMillis);
      socket.getOutputStream().write(head.getBytes(StandardCharsets.ISO_8859_1));
      socket.getOutputStream().flush();
      ByteArrayOutputStream all = new ByteArrayOutputStream();
      byte[] buffer = new byte[4096];
      int read;
      while ((read = socket.getInputStream().read(buffer)) != -1) {
        all.write(buffer, 0, read);
        if (isComplete(all.toString(StandardCharsets.UTF_8))) {
          break;
        }
      }
      return parse(all.toString(StandardCharsets.UTF_8));
    }
  }

  /** True once the head and the whole body (by Content-Length or chunked framing) have arrived. */
  private static boolean isComplete(String raw) {
    int split = raw.indexOf("\r\n\r\n");
    if (split < 0) {
      return false;
    }
    String lower = raw.substring(0, split).toLowerCase(Locale.ROOT);
    String body = raw.substring(split + 4);
    if (lower.contains("transfer-encoding: chunked")) {
      return body.endsWith("0\r\n\r\n");
    }
    int at = lower.indexOf("content-length:");
    if (at < 0) {
      return true;
    }
    int eol = lower.indexOf("\r\n", at);
    int length = Integer.parseInt(lower.substring(at + 15, eol < 0 ? lower.length() : eol).trim());
    return body.getBytes(StandardCharsets.UTF_8).length >= length;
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

  /** A request head with no body and no Connection header, for a request that sends no body. */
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
