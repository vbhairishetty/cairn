package app.cairn.extract.internal;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;
import tools.jackson.databind.JsonNode;

/**
 * A test-only JSON Schema (Draft 2020-12) checker for exactly the keywords {@code
 * services-table.schema.json} uses (T-028b decision Q5, so no schema library is added). A schema
 * with any other keyword is refused, so the checker can never pass a rule it does not know.
 */
final class JsonSchemaSubset {

  static final String DRAFT = "https://json-schema.org/draft/2020-12/schema";

  private static final Set<String> KEYWORDS =
      Set.of(
          "$schema",
          "$id",
          "title",
          "$defs",
          "$ref",
          "type",
          "required",
          "properties",
          "additionalProperties",
          "items",
          "minItems",
          "uniqueItems",
          "pattern",
          "minimum",
          "maximum",
          "minLength",
          "maxLength");

  private final JsonNode root;

  JsonSchemaSubset(JsonNode root) {
    if (!root.has("$schema") || !DRAFT.equals(root.get("$schema").stringValue())) {
      throw new IllegalArgumentException("not a Draft 2020-12 schema");
    }
    checkKeywords(root);
    this.root = root;
  }

  /** The errors of an instance, empty when it is valid. */
  List<String> errors(JsonNode instance) {
    List<String> errors = new ArrayList<>();
    check(root, instance, "$", errors);
    return errors;
  }

  private static void checkKeywords(JsonNode schema) {
    for (String keyword : schema.propertyNames()) {
      if (!KEYWORDS.contains(keyword)) {
        throw new IllegalArgumentException("unsupported keyword " + keyword);
      }
    }
    if (schema.has("additionalProperties") && !schema.get("additionalProperties").isBoolean()) {
      throw new IllegalArgumentException("additionalProperties must be a boolean");
    }
    for (String nested : List.of("properties", "$defs")) {
      if (schema.has(nested)) {
        for (String name : schema.get(nested).propertyNames()) {
          checkKeywords(schema.get(nested).get(name));
        }
      }
    }
    if (schema.has("items")) {
      checkKeywords(schema.get("items"));
    }
  }

  private void check(JsonNode schema, JsonNode value, String path, List<String> errors) {
    if (schema.has("$ref")) {
      String ref = schema.get("$ref").stringValue();
      if (!ref.startsWith("#/$defs/")) {
        throw new IllegalArgumentException("unsupported $ref");
      }
      check(root.get("$defs").get(ref.substring("#/$defs/".length())), value, path, errors);
    }
    if (schema.has("type") && !hasType(value, schema.get("type").stringValue())) {
      errors.add(path + " is not of type " + schema.get("type").stringValue());
      return;
    }
    if (value.isObject()) {
      checkObject(schema, value, path, errors);
    }
    if (value.isArray()) {
      checkArray(schema, value, path, errors);
    }
    if (value.isString()) {
      checkString(schema, value.stringValue(), path, errors);
    }
    if (value.isNumber()) {
      if (schema.has("minimum") && value.doubleValue() < schema.get("minimum").doubleValue()) {
        errors.add(path + " is below the minimum");
      }
      if (schema.has("maximum") && value.doubleValue() > schema.get("maximum").doubleValue()) {
        errors.add(path + " is above the maximum");
      }
    }
  }

  private void checkObject(JsonNode schema, JsonNode value, String path, List<String> errors) {
    if (schema.has("required")) {
      for (JsonNode name : schema.get("required")) {
        if (!value.has(name.stringValue())) {
          errors.add(path + " misses " + name.stringValue());
        }
      }
    }
    JsonNode properties = schema.get("properties");
    for (String name : value.propertyNames()) {
      if (properties != null && properties.has(name)) {
        check(properties.get(name), value.get(name), path + "." + name, errors);
      } else if (schema.has("additionalProperties")
          && !schema.get("additionalProperties").booleanValue()) {
        errors.add(path + " has the unknown property " + name);
      }
    }
  }

  private void checkArray(JsonNode schema, JsonNode value, String path, List<String> errors) {
    if (schema.has("minItems") && value.size() < schema.get("minItems").intValue()) {
      errors.add(path + " has too few items");
    }
    if (schema.has("uniqueItems") && schema.get("uniqueItems").booleanValue()) {
      Set<JsonNode> seen = new HashSet<>();
      for (JsonNode item : value) {
        if (!seen.add(item)) {
          errors.add(path + " has duplicate items");
        }
      }
    }
    if (schema.has("items")) {
      int i = 0;
      for (JsonNode item : value) {
        check(schema.get("items"), item, path + "[" + i++ + "]", errors);
      }
    }
  }

  private static void checkString(JsonNode schema, String text, String path, List<String> errors) {
    int length = text.codePointCount(0, text.length());
    if (schema.has("minLength") && length < schema.get("minLength").intValue()) {
      errors.add(path + " is too short");
    }
    if (schema.has("maxLength") && length > schema.get("maxLength").intValue()) {
      errors.add(path + " is too long");
    }
    if (schema.has("pattern")
        && !Pattern.compile(schema.get("pattern").stringValue()).matcher(text).find()) {
      errors.add(path + " does not match its pattern");
    }
  }

  private static boolean hasType(JsonNode value, String type) {
    return switch (type) {
      case "object" -> value.isObject();
      case "array" -> value.isArray();
      case "string" -> value.isString();
      case "integer" -> value.isIntegralNumber();
      default -> throw new IllegalArgumentException("unsupported type " + type);
    };
  }
}
