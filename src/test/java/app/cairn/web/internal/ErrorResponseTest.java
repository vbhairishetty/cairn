package app.cairn.web.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import app.cairn.CairnApplication;
import app.cairn.TestcontainersConfiguration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Import;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/** TM-08 for responses: an error never echoes what the client sent, in the body or the logs. */
@SpringBootTest(classes = CairnApplication.class, properties = "cairn.jobs.worker-enabled=false")
@Import(TestcontainersConfiguration.class)
@ExtendWith(OutputCaptureExtension.class)
class ErrorResponseTest {

  private static final String CLIENT_VALUE = "not-a-uuid-Synthetic-Marker-7431";
  private static final String RESOLVER_LOGGER =
      "logging.level.org.springframework.web.servlet.mvc.support.DefaultHandlerExceptionResolver";

  @Autowired private WebApplicationContext context;
  @Autowired private Environment environment;

  private MockMvc mvc;

  @BeforeEach
  void setUp() {
    mvc =
        MockMvcBuilders.webAppContextSetup(context)
            .defaultRequest(get("/").header(HttpHeaders.HOST, "localhost"))
            .apply(springSecurity())
            .build();
  }

  @Test
  void jobIdThatIsNotAUuidIs400InvalidRequestWithFixedDetail(CapturedOutput output)
      throws Exception {
    MvcResult result =
        mvc.perform(get("/api/v1/jobs/{id}", CLIENT_VALUE))
            .andExpect(status().isBadRequest())
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
            .andExpect(jsonPath("$.code").value("invalid_request"))
            .andExpect(jsonPath("$.detail").value("the request is not valid"))
            .andReturn();

    assertThat(result.getResponse().getContentAsString()).doesNotContain(CLIENT_VALUE);
    assertThat(output.getAll()).doesNotContain(CLIENT_VALUE);
  }

  @Test
  void theApplicationRegistersTheBindAddressCheck() {
    assertThat(context.getBeansOfType(BindAddressCheck.class)).hasSize(1);
  }

  @Test
  void theFrameworkResolverLogLevelIsNoLongerForcedUp() {
    assertThat(environment.getProperty(RESOLVER_LOGGER)).isNull();
  }
}
