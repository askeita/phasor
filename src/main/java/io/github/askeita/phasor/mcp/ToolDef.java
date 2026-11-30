package io.github.askeita.phasor.mcp;

import io.modelcontextprotocol.server.McpServerFeatures;
import io.modelcontextprotocol.spec.McpSchema;

import java.util.Map;
import java.util.function.Function;

record ToolDef(String name, String description, Map<String, Object> inputSchema,
               Function<Map<String, Object>, McpSchema.CallToolResult> handler) {

    McpServerFeatures.SyncToolSpecification toSpec() {
        McpSchema.Tool tool = McpSchema.Tool.builder().name(name).description(description)
                .inputSchema(inputSchema).build();
        return McpServerFeatures.SyncToolSpecification.builder().tool(tool)
                .callHandler((exchange, request) -> handler.apply(request.arguments())).build();
    }
}
