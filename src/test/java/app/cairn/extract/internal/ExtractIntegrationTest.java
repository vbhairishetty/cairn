package app.cairn.extract.internal;

import app.cairn.CairnApplication;
import app.cairn.TestcontainersConfiguration;
import app.cairn.documents.DocumentsTestConfiguration;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

/**
 * One shared context for the extract integration tests: the real handler and writer with a scripted
 * extractor, its own data directory, and the background scheduler off.
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@SpringBootTest(classes = CairnApplication.class, properties = "cairn.jobs.worker-enabled=false")
@Import({
  TestcontainersConfiguration.class,
  DocumentsTestConfiguration.class,
  ExtractTestConfiguration.class
})
@interface ExtractIntegrationTest {}
