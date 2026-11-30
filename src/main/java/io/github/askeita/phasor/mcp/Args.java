package io.github.askeita.phasor.mcp;

import io.github.askeita.phasor.sim.PhasorException;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Typed, validating accessor for MCP tool arguments; errors are phrased for the calling LLM. */
final class Args {

    private final Map<String, Object> map;

    Args(Map<String, Object> map) {
        this.map = map == null ? Map.of() : map;
    }

    boolean has(String name) {
        return map.get(name) != null;
    }

    String str(String name, String fallback) {
        Object v = map.get(name);
        return v == null ? fallback : v.toString();
    }

    String requireStr(String name) {
        Object v = map.get(name);
        if (v == null || v.toString().isBlank()) {
            throw new PhasorException("missing required argument '" + name + "'");
        }
        return v.toString();
    }

    Double optNum(String name) {
        Object v = map.get(name);
        if (v == null) {
            return null;
        }
        if (v instanceof Number n) {
            if (!Double.isFinite(n.doubleValue())) {
                throw new PhasorException("argument '" + name + "' must be a finite number");
            }
            return n.doubleValue();
        }
        try {
            return Double.parseDouble(v.toString().trim());
        } catch (NumberFormatException e) {
            throw new PhasorException("argument '" + name + "' must be a number, got '" + v + "'");
        }
    }

    double num(String name, double fallback) {
        Double v = optNum(name);
        return v == null ? fallback : v;
    }

    double requireNum(String name) {
        Double v = optNum(name);
        if (v == null) {
            throw new PhasorException("missing required argument '" + name + "'");
        }
        return v;
    }

    int integer(String name, int fallback) {
        Double v = optNum(name);
        return v == null ? fallback : (int) Math.round(v);
    }

    boolean bool(String name, boolean fallback) {
        Object v = map.get(name);
        if (v == null) {
            return fallback;
        }
        if (v instanceof Boolean b) {
            return b;
        }
        return Boolean.parseBoolean(v.toString());
    }

    @SuppressWarnings("unchecked")
    Map<String, Object> obj(String name) {
        Object v = map.get(name);
        if (v == null) {
            return null;
        }
        if (v instanceof Map<?, ?> m) {
            return (Map<String, Object>) m;
        }
        throw new PhasorException("argument '" + name + "' must be an object");
    }

    /** Parses [[x, y], ...] into coordinate pairs. */
    List<double[]> points(String name) {
        Object v = map.get(name);
        if (!(v instanceof List<?> list) || list.isEmpty()) {
            throw new PhasorException("argument '" + name + "' must be a non-empty array of [x, y] pairs");
        }
        List<double[]> out = new ArrayList<>();
        for (Object item : list) {
            if (item instanceof List<?> pair && pair.size() == 2
                    && pair.get(0) instanceof Number a && pair.get(1) instanceof Number b) {
                out.add(new double[]{a.doubleValue(), b.doubleValue()});
            } else {
                throw new PhasorException("argument '" + name + "' must contain [x, y] number pairs, got " + item);
            }
        }
        return out;
    }
}
