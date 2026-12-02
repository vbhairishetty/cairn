package app.cairn.web.internal;

import org.springframework.boot.web.server.autoconfigure.ServerProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Registers the startup bind-address warning (TM-07). */
@Configuration(proxyBeanMethods = false)
class BindAddressConfiguration {

  @Bean
  BindAddressCheck bindAddressCheck(ServerProperties properties) {
    return new BindAddressCheck(properties);
  }
}
