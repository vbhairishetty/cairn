package app.cairn.web.internal;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.time.Duration;

/**
 * Test helper: every request carries a timeout, and a stalled request fails the test with a message
 * that names it, so a slow answer is explained instead of hanging the build.
 */
final class BoundedHttp {

  static final Duration UPLOAD_TIMEOUT = Duration.ofSeconds(60);
  static final Duration QUICK_TIMEOUT = Duration.ofSeconds(10);

  private BoundedHttp() {}

  static HttpResponse<String> get(HttpClient client, URI uri, String name, Duration timeout)
      throws IOException, InterruptedException {
    return send(client, HttpRequest.newBuilder(uri).GET(), name, timeout);
  }

  static HttpResponse<String> send(
      HttpClient client, HttpRequest.Builder request, String name, Duration timeout)
      throws IOException, InterruptedException {
    try {
      return client.send(request.timeout(timeout).build(), HttpResponse.BodyHandlers.ofString());
    } catch (HttpTimeoutException e) {
      throw new AssertionError(
          "request '" + name + "' did not answer within " + timeout.toMillis() + " ms", e);
    }
  }
}
