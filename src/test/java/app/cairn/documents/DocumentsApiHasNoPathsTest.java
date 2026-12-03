package app.cairn.documents;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.GenericArrayType;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.RecordComponent;
import java.lang.reflect.Type;
import java.lang.reflect.WildcardType;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * T-002 security S1 and T-018 criterion 2: no public method or record component of the documents
 * module's root types hands out a file location, so other modules can reach stored files only
 * through {@link DocumentStore#open}.
 */
class DocumentsApiHasNoPathsTest {

  @Test
  void noPublicRootTypeReturnsAPathAFileOrTheStorageName() throws Exception {
    List<Class<?>> types = rootTypes();
    List<String> offences = new ArrayList<>();

    for (Class<?> type : types) {
      for (Method method : type.getMethods()) {
        check(type, method.getName(), method.getGenericReturnType(), offences);
      }
      if (type.isRecord()) {
        for (RecordComponent component : type.getRecordComponents()) {
          check(type, component.getName(), component.getGenericType(), offences);
        }
      }
    }

    assertThat(types)
        .as("the scan found the root types")
        .contains(DocumentStore.class, StoredDocument.class, StoreResult.Stored.class);
    assertThat(offences).isEmpty();
  }

  private static void check(Class<?> owner, String name, Type type, List<String> offences) {
    String lower = name.toLowerCase(Locale.ROOT);
    if (mentionsAFile(type) || lower.contains("storage") || lower.contains("path")) {
      offences.add(owner.getName() + "." + name + " : " + type.getTypeName());
    }
  }

  private static boolean mentionsAFile(Type type) {
    return switch (type) {
      case Class<?> c when c.isArray() -> mentionsAFile(c.getComponentType());
      case Class<?> c -> Path.class.isAssignableFrom(c) || File.class.isAssignableFrom(c);
      case ParameterizedType p ->
          mentionsAFile(p.getRawType())
              || Arrays.stream(p.getActualTypeArguments())
                  .anyMatch(DocumentsApiHasNoPathsTest::mentionsAFile);
      case GenericArrayType g -> mentionsAFile(g.getGenericComponentType());
      case WildcardType w ->
          Stream.concat(Arrays.stream(w.getUpperBounds()), Arrays.stream(w.getLowerBounds()))
              .anyMatch(DocumentsApiHasNoPathsTest::mentionsAFile);
      default -> false;
    };
  }

  // Main classes only: the folder DocumentStore was loaded from, never test classes.
  private static List<Class<?>> rootTypes()
      throws IOException, URISyntaxException, ClassNotFoundException {
    Path root =
        Path.of(DocumentStore.class.getProtectionDomain().getCodeSource().getLocation().toURI());
    Path folder = root.resolve("app/cairn/documents");
    List<Class<?>> types = new ArrayList<>();
    try (Stream<Path> files = Files.list(folder)) {
      for (Path file : files.filter(f -> f.toString().endsWith(".class")).toList()) {
        String simple = file.getFileName().toString().replace(".class", "");
        if (simple.equals("package-info")) {
          continue;
        }
        Class<?> type = Class.forName("app.cairn.documents." + simple);
        if (Modifier.isPublic(type.getModifiers())) {
          types.add(type);
        }
      }
    }
    return types;
  }
}
