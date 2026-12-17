package app.cairn.engine;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noFields;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noMethods;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.lang.ArchRule;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Criterion 8: the engine is pure. No floating-point money, no logging, no Spring, no I/O and no
 * clock in {@code app.cairn.engine..}. Each rule is also checked against an impure class, so a rule
 * that matches nothing cannot pass.
 */
class EnginePurityTest {

  private static final String ENGINE = "app.cairn.engine..";
  private static final JavaClasses PRODUCTION =
      new ClassFileImporter()
          .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
          .importPackages("app.cairn.engine");
  private static final JavaClasses IMPURE = new ClassFileImporter().importClasses(Impure.class);

  private static final ArchRule NO_FLOATING_POINT_FIELDS =
      noFields()
          .that()
          .areDeclaredInClassesThat()
          .resideInAPackage(ENGINE)
          .should()
          .haveRawType(double.class)
          .orShould()
          .haveRawType(float.class)
          .orShould()
          .haveRawType(Double.class)
          .orShould()
          .haveRawType(Float.class);

  private static final ArchRule NO_FLOATING_POINT_RETURNS =
      noMethods()
          .that()
          .areDeclaredInClassesThat()
          .resideInAPackage(ENGINE)
          .should()
          .haveRawReturnType(double.class)
          .orShould()
          .haveRawReturnType(float.class);

  private static final ArchRule NO_LOGGING =
      noClasses()
          .that()
          .resideInAPackage(ENGINE)
          .should()
          .dependOnClassesThat()
          .resideInAnyPackage("java.util.logging..", "org.slf4j..", "ch.qos.logback..");

  // package-info carries the Modulith annotation, which is metadata, not a Spring bean.
  private static final ArchRule NO_SPRING_IO_OR_CLOCK =
      noClasses()
          .that()
          .resideInAPackage(ENGINE)
          .and()
          .doNotHaveSimpleName("package-info")
          .should()
          .dependOnClassesThat()
          .resideInAnyPackage("org.springframework..", "java.io..", "java.nio..", "java.net..")
          .orShould()
          .dependOnClassesThat()
          .haveFullyQualifiedName("java.time.Clock");

  private static final List<ArchRule> RULES =
      List.of(
          NO_FLOATING_POINT_FIELDS, NO_FLOATING_POINT_RETURNS, NO_LOGGING, NO_SPRING_IO_OR_CLOCK);

  @Test
  void productionEngineClassesAreFreeOfFloatingPointLoggingSpringIoAndClock() {
    RULES.forEach(rule -> rule.check(PRODUCTION));
  }

  @Test
  void floatingPointFieldRuleCatchesAnImpureClass() {
    assertThatThrownBy(() -> NO_FLOATING_POINT_FIELDS.check(IMPURE))
        .isInstanceOf(AssertionError.class);
  }

  @Test
  void floatingPointReturnRuleCatchesAnImpureClass() {
    assertThatThrownBy(() -> NO_FLOATING_POINT_RETURNS.check(IMPURE))
        .isInstanceOf(AssertionError.class);
  }

  @Test
  void loggingRuleCatchesAnImpureClass() {
    assertThatThrownBy(() -> NO_LOGGING.check(IMPURE)).isInstanceOf(AssertionError.class);
  }

  @Test
  void springIoAndClockRuleCatchesAnImpureClass() {
    assertThatThrownBy(() -> NO_SPRING_IO_OR_CLOCK.check(IMPURE))
        .isInstanceOf(AssertionError.class);
  }

  /** A negative control: everything the rules forbid. Never used outside this test. */
  static final class Impure {
    // Package-private so the compiler does not report them as unused; only their types matter.
    static final Logger LOG = LoggerFactory.getLogger(Impure.class);
    double amount;
    final java.time.Clock clock = java.time.Clock.systemUTC();

    float rate() {
      return 0.2f;
    }

    java.io.File file() {
      return new java.io.File("x");
    }
  }
}
