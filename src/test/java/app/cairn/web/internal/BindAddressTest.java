package app.cairn.web.internal;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import java.net.InetAddress;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.web.server.autoconfigure.ServerProperties;
import org.springframework.context.annotation.Import;

/**
 * TM-07: Cairn listens on this machine only unless the user says otherwise, and says so loudly when
 * they do. Loads the real application.yml, so the shipped default is what is tested.
 */
class BindAddressTest {

  private final ListAppender<ILoggingEvent> logs = new ListAppender<>();
  private final Logger logger = (Logger) LoggerFactory.getLogger(BindAddressCheck.class);

  private final ApplicationContextRunner runner =
      new ApplicationContextRunner()
          .withInitializer(new ConfigDataApplicationContextInitializer())
          .withUserConfiguration(Config.class);

  @BeforeEach
  void captureLogs() {
    logs.start();
    logger.addAppender(logs);
  }

  @AfterEach
  void stopCapturing() {
    logger.detachAppender(logs);
  }

  @Test
  void defaultConfigurationBindsToLoopbackAndLogsNoWarning() {
    runner.run(context -> {
      InetAddress address = context.getBean(ServerProperties.class).getAddress();

      assertThat(address).isNotNull();
      assertThat(address.isLoopbackAddress()).isTrue();
      assertThat(address.getHostAddress()).isEqualTo("127.0.0.1");
      assertThat(logs.list).isEmpty();
    });
  }

  @ParameterizedTest
  @ValueSource(strings = {"0.0.0.0", "192.168.1.20", "::"})
  void addressThatIsNotLoopbackStartsAndLogsOneWarningNamingTheSetting(String address) {
    runner
        .withPropertyValues("server.address=" + address)
        .run(context -> {
          assertThat(context).hasNotFailed();
          assertThat(logs.list).hasSize(1);
          ILoggingEvent warning = logs.list.get(0);
          assertThat(warning.getLevel()).isEqualTo(Level.WARN);
          assertThat(warning.getFormattedMessage()).contains("server.address");
          assertThat(warning.getFormattedMessage()).doesNotContain(address);
        });
  }

  @Test
  void loopbackIpv6AddressLogsNoWarning() {
    runner.withPropertyValues("server.address=::1").run(context -> assertThat(logs.list).isEmpty());
  }

  @Test
  void aServerThatListensOnEveryInterfaceBecauseNoAddressIsSetLogsTheWarning() {
    // Setting the value to empty is how a user unsets it, and Tomcat then binds to every interface.
    runner.withPropertyValues("server.address=").run(context -> assertThat(logs.list).hasSize(1));
  }

  /** The application's own registration, plus the properties bean Spring Boot provides. */
  @EnableConfigurationProperties(ServerProperties.class)
  @Import(BindAddressConfiguration.class)
  static class Config {}
}
