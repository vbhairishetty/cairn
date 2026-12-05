package app.cairn.web.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpServer;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

class BoundedHttpTest {

  private static final HttpClient CLIENT = HttpClient.newHttpClient();

  @Test
  @Timeout(10)
  void aRequestThatNeverAnswersFailsFastNamingTheRequest() throws Exception {
    CountDownLatch release = new CountDownLatch(1);
    HttpServer server =
        HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
    server.createContext(
        "/",
        exchange -> {
          try {
            release.await();
          } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
          }
          exchange.close();
        });
    server.start();
    try {
      URI uri = uri(server, "/stall");
      long start = System.nanoTime();

      assertThatThrownBy(
              () -> BoundedHttp.get(CLIENT, uri, "csrf token probe", Duration.ofMillis(300)))
          .isInstanceOf(AssertionError.class)
          .hasMessageContaining("csrf token probe")
          .hasMessageContaining("did not answer within");

      assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(5));
    } finally {
      release.countDown();
      server.stop(0);
    }
  }

  @Test
  void anAnsweredRequestReturnsItsResponse() throws Exception {
    HttpServer server =
        HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
    server.createContext(
        "/",
        exchange -> {
          exchange.sendResponseHeaders(204, -1);
          exchange.close();
        });
    server.start();
    try {
      URI uri = uri(server, "/ok");

      HttpResponse<String> response =
          BoundedHttp.get(CLIENT, uri, "ok probe", Duration.ofSeconds(5));

      assertThat(response.statusCode()).isEqualTo(204);
    } finally {
      server.stop(0);
    }
  }

  private static URI uri(HttpServer server, String path) throws Exception {
    InetSocketAddress address = server.getAddress();
    return new URI(
        "http", null, address.getAddress().getHostAddress(), address.getPort(), path, null, null);
  }
}
