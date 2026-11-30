package io.github.askeita.phasor.mcp;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Minimal JSON-Schema builder for tool input schemas. */
final class Schema {

    private final Map<String, Object> properties = new LinkedHashMap<>();
    private final List<String> required = new ArrayList<>();

    static Schema object() {
        return new Schema();
    }

    private Schema add(String name, String type, String description, boolean req, List<String> enumValues) {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("type", type);
        p.put("description", description);
        if (enumValues != null && !enumValues.isEmpty()) {
            p.put("enum", enumValues);
        }
        properties.put(name, p);
        if (req) {
            required.add(name);
        }
        return this;
    }

    Schema string(String name, String description, boolean req) {
        return add(name, "string", description, req, null);
    }

    Schema string(String name, String description, boolean req, String... enumValues) {
        return add(name, "string", description, req, List.of(enumValues));
    }

    Schema number(String name, String description, boolean req) {
        return add(name, "number", description, req, null);
    }

    Schema integer(String name, String description, boolean req) {
        return add(name, "integer", description, req, null);
    }

    Schema bool(String name, String description) {
        return add(name, "boolean", description, false, null);
    }

    Schema object(String name, String description) {
        return add(name, "object", description, false, null);
    }

    Schema points(String name, String description, boolean req) {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("type", "array");
        p.put("description", description);
        p.put("items", Map.of("type", "array", "items", Map.of("type", "number"), "minItems", 2, "maxItems", 2));
        properties.put(name, p);
        if (req) {
            required.add(name);
        }
        return this;
    }

    Map<String, Object> build() {
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "object");
        schema.put("properties", properties);
        if (!required.isEmpty()) {
            schema.put("required", required);
        }
        return schema;
    }
}
