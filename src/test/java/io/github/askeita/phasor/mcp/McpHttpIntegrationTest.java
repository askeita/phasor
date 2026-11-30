package io.github.askeita.phasor.mcp;

import io.github.askeita.phasor.session.SessionManager;
import io.modelcontextprotocol.client.McpClient;
import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.client.transport.HttpClientStreamableHttpTransport;
import io.modelcontextprotocol.json.McpJsonDefaults;
import io.modelcontextprotocol.spec.McpSchema;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.Base64;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Runs the server over Streamable HTTP on a free local port and drives it with the SDK HTTP client. */
class McpHttpIntegrationTest {

    @Test
    void streamableHttpServesTheSameToolsIncludingImages() throws Exception {
        System.setProperty("java.awt.headless", "true");
        SessionManager sessions = new SessionManager(SessionManager.Config.fromEnvironment());
        try (HttpTransportLauncher http = HttpTransportLauncher.start("127.0.0.1", 0, new PhasorTools(sessions),
                McpServerMain.INSTRUCTIONS)) {
            HttpClientStreamableHttpTransport transport = HttpClientStreamableHttpTransport
                    .builder("http://127.0.0.1:" + http.port()).endpoint(HttpTransportLauncher.ENDPOINT).build();
            try (McpSyncClient client = McpClient.sync(transport).requestTimeout(Duration.ofSeconds(60)).build()) {
                client.initialize();
                assertTrue(client.listTools().tools().stream().anyMatch(t -> t.name().equals("inspect_field")));

                McpSchema.CallToolResult created = client.callTool(new McpSchema.CallToolRequest("create_simulation",
                        Map.of("mode", "em", "domain_width_m", 0.4, "domain_height_m", 0.4, "f_max_hz", 2.0e9)));
                assertFalse(Boolean.TRUE.equals(created.isError()), created.toString());
                String json = ((McpSchema.TextContent) created.content().get(0)).text();
                String id = McpJsonDefaults.getMapper().readValue(json, Map.class).get("simulation_id").toString();

                client.callTool(new McpSchema.CallToolRequest("add_source", Map.of("simulation_id", id, "x", 0.2,
                        "y", 0.2, "frequency_hz", 1.5e9)));
                client.callTool(new McpSchema.CallToolRequest("run_simulation", Map.of("simulation_id", id,
                        "steps", 100)));
                McpSchema.CallToolResult img = client.callTool(new McpSchema.CallToolRequest("inspect_field",
                        Map.of("simulation_id", id)));
                McpSchema.ImageContent ic = (McpSchema.ImageContent) img.content().stream()
                        .filter(McpSchema.ImageContent.class::isInstance).findFirst().orElseThrow();
                assertEquals((byte) 0x89, Base64.getDecoder().decode(ic.data())[0]);
            }
        } finally {
            sessions.close();
        }
    }
}
