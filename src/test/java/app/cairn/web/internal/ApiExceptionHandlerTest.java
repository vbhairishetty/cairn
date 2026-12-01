package app.cairn.web.internal;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;

class ApiExceptionHandlerTest {

  @Test
  void unexpectedErrorIsA500ProblemWithoutTheExceptionMessage() {
    ResponseEntity<ProblemDetail> response =
        new ApiExceptionHandler(null)
            .unexpected(new IllegalStateException("/Users/someone/data/secret.pdf failed"));

    assertThat(response.getStatusCode().value()).isEqualTo(500);
    assertThat(response.getBody()).isNotNull();
    assertThat(response.getBody().getProperties()).containsEntry("code", "internal_error");
    assertThat(response.getBody().getDetail()).isEqualTo("the request failed");
    assertThat(response.getBody().toString()).doesNotContain("secret.pdf");
  }
}
