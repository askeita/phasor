package io.github.askeita.phasor.mcp;

import io.github.askeita.phasor.sim.PhasorException;
import io.modelcontextprotocol.json.McpJsonDefaults;
import io.modelcontextprotocol.json.McpJsonMapper;
import io.modelcontextprotocol.spec.McpSchema;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Base64;
import java.util.Map;
import java.util.function.Function;

/** Maps tool handlers onto MCP results: JSON text, optional PNG image, and LLM-readable errors. */
final class ToolResults {

    private static final Logger LOG = LoggerFactory.getLogger(ToolResults.class);

    private ToolResults() {
    }

    static McpSchema.CallToolResult json(Object payload) {
        return McpSchema.CallToolResult.builder().addTextContent(toJson(payload)).isError(false).build();
    }

    static McpSchema.CallToolResult imageWithJson(byte[] png, Object payload) {
        return McpSchema.CallToolResult.builder()
                .addContent(McpSchema.ImageContent.builder(Base64.getEncoder().encodeToString(png), "image/png")
                        .build())
                .addTextContent(toJson(payload))
                .isError(false)
                .build();
    }

    static McpSchema.CallToolResult error(String message) {
        return McpSchema.CallToolResult.builder().addTextContent("Error: " + message).isError(true).build();
    }

    /** Wraps a handler so that every failure becomes an isError result instead of a protocol error. */
    static Function<Map<String, Object>, McpSchema.CallToolResult> guarded(String tool, Handler handler) {
        return arguments -> {
            try {
                return handler.handle(new Args(arguments));
            } catch (PhasorException | IllegalArgumentException e) {
                return error(e.getMessage());
            } catch (RuntimeException | java.io.IOException e) {
                LOG.error("tool {} failed", tool, e);
                return error("internal error in " + tool + ": " + e);
            }
        };
    }

    private static String toJson(Object payload) {
        try {
            McpJsonMapper mapper = McpJsonDefaults.getMapper();
            return mapper.writeValueAsString(payload);
        } catch (java.io.IOException e) {
            throw new IllegalStateException("cannot serialise response", e);
        }
    }

    @FunctionalInterface
    interface Handler {
        McpSchema.CallToolResult handle(Args args) throws java.io.IOException;
    }
}
