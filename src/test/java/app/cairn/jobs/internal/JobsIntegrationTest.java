package app.cairn.jobs.internal;

import app.cairn.CairnApplication;
import app.cairn.TestcontainersConfiguration;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

/**
 * One shared context for the jobs integration tests: the background scheduler is off, so each test
 * drives the worker with {@link JobWorker#pollOnce()} and a movable clock. The real extract handler
 * is off, so {@link ScriptedJobHandler} is the only handler for extract jobs.
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@SpringBootTest(
    classes = CairnApplication.class,
    properties = {"cairn.jobs.worker-enabled=false", "cairn.extract.handler-enabled=false"})
@Import({TestcontainersConfiguration.class, JobsTestConfiguration.class})
@interface JobsIntegrationTest {}
