package app.cairn.web.internal;

import jakarta.servlet.MultipartConfigElement;
import java.nio.file.Path;
import org.springframework.boot.servlet.autoconfigure.MultipartProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Tomcat reads a relative multipart location against its own temp folder, so the configured one
 * (inside the data directory, which may be relative) is made absolute here.
 */
@Configuration(proxyBeanMethods = false)
class MultipartConfiguration {

  @Bean
  MultipartConfigElement multipartConfigElement(MultipartProperties properties) {
    MultipartConfigElement configured = properties.createMultipartConfig();
    String location = configured.getLocation();
    return new MultipartConfigElement(
        location.isEmpty() ? location : Path.of(location).toAbsolutePath().normalize().toString(),
        configured.getMaxFileSize(),
        configured.getMaxRequestSize(),
        configured.getFileSizeThreshold());
  }
}
