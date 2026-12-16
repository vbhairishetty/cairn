package app.cairn.extract.internal;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.Dependency;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.domain.JavaMethodCall;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.lang.ArchRule;
import java.io.File;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;
import javax.imageio.ImageIO;
import org.apache.pdfbox.contentstream.PDFGraphicsStreamEngine;
import org.apache.pdfbox.contentstream.PDFStreamEngine;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;

/**
 * Criterion 2 (TM-01) and T-028a criterion 5: the child never renders or decodes an image. ArchUnit
 * scans the compiled classes of {@link TextExtractorMain} and every {@code extract.internal} class
 * it reaches, and the classpath is checked for JBIG2 and JPEG 2000 decoder plugins. The only stream
 * engines are {@link TextLineStripper} and {@link ShapeCollector}.
 */
class ChildDoesNotRenderTest {

  private static final String PACKAGE = "app.cairn.extract.internal";
  private static final Set<String> ALLOWED_STREAM_ENGINES =
      Set.of(
          PDFTextStripper.class.getName(),
          TextLineStripper.class.getName(),
          PDFGraphicsStreamEngine.class.getName(),
          ShapeCollector.class.getName());
  private static final Set<String> FORBIDDEN_CLASSES =
      Set.of(
          "org.apache.pdfbox.rendering.PDFRenderer",
          "org.apache.pdfbox.rendering.PageDrawer",
          "org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject");
  private static final Set<String> FORBIDDEN_METHODS = Set.of("getImage", "getOpaqueImage");
  private static final Pattern IMAGE_PLUGIN =
      Pattern.compile("jbig2|jai-imageio|jpeg2000|jpeg-2000|openjpeg|jj2000");

  private static final JavaClasses CLASSES = new ClassFileImporter().importPackages(PACKAGE);

  @Test
  void theChildReachesOnlyTheTextStripperTheShapeCollectorAndTheirEngines() {
    Set<JavaClass> closure = closure(TextExtractorMain.class);

    assertThat(closure.stream().map(JavaClass::getName))
        .contains(
            TextExtractorMain.class.getName(),
            TextLineStripper.class.getName(),
            ShapeCollector.class.getName());
    rule(closure).check(CLASSES);
  }

  @Test
  void theOnlyStreamEnginesInTheChildAreTheTwoNamedSubclasses() {
    Set<JavaClass> closure = closure(TextExtractorMain.class);

    assertThat(closure)
        .filteredOn(javaClass -> javaClass.isAssignableTo(PDFStreamEngine.class))
        .extracting(JavaClass::getName)
        .containsExactlyInAnyOrder(
            TextLineStripper.class.getName(), ShapeCollector.class.getName());
    assertThat(TextLineStripper.class.getSuperclass()).isEqualTo(PDFTextStripper.class);
    assertThat(ShapeCollector.class.getSuperclass()).isEqualTo(PDFGraphicsStreamEngine.class);
  }

  /** The rule is not vacuous: the image-decoding negative control breaks it. */
  @Test
  void theRuleCatchesAMainThatDecodesAnImage() {
    JavaClasses withTests =
        new ClassFileImporter().importClasses(ImageDecodingMain.class, TextExtractorMain.class);
    Set<JavaClass> closure = Set.of(withTests.get(ImageDecodingMain.class));

    assertThat(rule(closure).evaluate(withTests).hasViolation()).isTrue();
  }

  @Test
  void noJbig2OrJpeg2000DecoderIsOnTheClassPath() {
    List<String> entries =
        List.of(System.getProperty("java.class.path").split(Pattern.quote(File.pathSeparator)));

    assertThat(entries)
        .noneMatch(entry -> IMAGE_PLUGIN.matcher(entry.toLowerCase(Locale.ROOT)).find());
    assertThat(ImageIO.getImageReadersByFormatName("JBIG2")).isExhausted();
    assertThat(ImageIO.getImageReadersByFormatName("JPEG2000")).isExhausted();
    assertThat(ImageIO.getImageReadersByFormatName("jpeg 2000")).isExhausted();
    assertThat(loadable("org.apache.pdfbox.jbig2.JBIG2ImageReader")).isFalse();
    assertThat(loadable("com.github.jaiimageio.jpeg2000.impl.J2KImageReader")).isFalse();
  }

  private static boolean loadable(String name) {
    try {
      Class.forName(name, false, ChildDoesNotRenderTest.class.getClassLoader());
      return true;
    } catch (ClassNotFoundException e) {
      return false;
    }
  }

  private static ArchRule rule(Set<JavaClass> closure) {
    DescribedPredicate<JavaClass> inClosure =
        DescribedPredicate.describe("reached from the child's main", closure::contains);
    DescribedPredicate<JavaClass> forbidden =
        DescribedPredicate.describe(
            "render, decode images or run another stream engine",
            target ->
                target.getPackageName().startsWith("org.apache.pdfbox.rendering")
                    || target.getPackageName().startsWith("javax.imageio")
                    || FORBIDDEN_CLASSES.contains(target.getName())
                    || (target.isAssignableTo(PDFStreamEngine.class)
                        && !ALLOWED_STREAM_ENGINES.contains(target.getName())));
    DescribedPredicate<JavaMethodCall> decodesImages =
        DescribedPredicate.describe(
            "call getImage or getOpaqueImage",
            call -> FORBIDDEN_METHODS.contains(call.getTarget().getName()));
    return noClasses()
        .that(inClosure)
        .should()
        .dependOnClassesThat(forbidden)
        .orShould()
        .callMethodWhere(decodesImages);
  }

  /** The class and every class of this package it depends on, directly or through others. */
  private static Set<JavaClass> closure(Class<?> start) {
    Set<JavaClass> seen = new LinkedHashSet<>();
    Deque<JavaClass> work = new ArrayDeque<>(List.of(CLASSES.get(start)));
    while (!work.isEmpty()) {
      JavaClass next = work.pop();
      if (seen.add(next)) {
        next.getDirectDependenciesFromSelf().stream()
            .map(Dependency::getTargetClass)
            .filter(target -> target.getPackageName().equals(PACKAGE))
            .forEach(work::push);
      }
    }
    return seen;
  }
}
