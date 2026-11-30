package app.cairn.jobs.internal;

import app.cairn.jobs.JobHandler;
import java.time.Clock;
import java.util.List;
import java.util.UUID;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(JobsProperties.class)
class JobsConfiguration {

  @Bean
  Clock systemClock() {
    return Clock.systemUTC();
  }

  @Bean
  JobWorker jobWorker(
      JobRepository repository, List<JobHandler> handlers, Clock clock, JobsProperties properties) {
    return new JobWorker(
        repository, handlers, new RetryPolicy(), clock, properties, "worker-" + UUID.randomUUID());
  }
}
