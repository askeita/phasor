package io.github.askeita.phasor.mcp;

import io.modelcontextprotocol.client.McpClient;
import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.client.transport.ServerParameters;
import io.modelcontextprotocol.client.transport.StdioClientTransport;
import io.modelcontextprotocol.json.McpJsonDefaults;
import io.modelcontextprotocol.json.McpJsonMapper;
import io.modelcontextprotocol.spec.McpSchema;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.File;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

/** Spawns the real server as a child process and drives it through the MCP stdio protocol. */
class McpStdioIntegrationTest {

    private static McpSyncClient client;
    private static final McpJsonMapper JSON = McpJsonDefaults.getMapper();

    @BeforeAll
    static void start() {
        String java = System.getProperty("java.home") + File.separator + "bin" + File.separator + "java";
        ServerParameters params = ServerParameters.builder(java)
                .args("-Djava.awt.headless=true", "-cp", System.getProperty("java.class.path"),
                        McpServerMain.class.getName())
                .build();
        client = McpClient.sync(new StdioClientTransport(params, JSON)).requestTimeout(Duration.ofSeconds(60))
                .build();
        client.initialize();
    }

    @AfterAll
    static void stop() {
        client.close();
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> text(McpSchema.CallToolResult r) throws Exception {
        String t = r.content().stream().filter(McpSchema.TextContent.class::isInstance)
                .map(c -> ((McpSchema.TextContent) c).text()).findFirst().orElseThrow();
        return JSON.readValue(t, Map.class);
    }

    private static McpSchema.CallToolResult call(String tool, Map<String, Object> args) {
        return client.callTool(new McpSchema.CallToolRequest(tool, args));
    }

    private static boolean ok(McpSchema.CallToolResult r) {
        return !Boolean.TRUE.equals(r.isError());
    }

    @Test
    void listsAllTools() {
        Set<String> names = client.listTools().tools().stream().map(McpSchema.Tool::name)
                .collect(Collectors.toSet());
        assertTrue(names.containsAll(List.of("create_simulation", "add_geometry", "add_source", "add_probe",
                "run_simulation", "inspect_field", "get_probe_data", "reset_simulation", "delete_simulation",
                "list_simulations", "get_simulation", "remove_object", "list_materials")), names.toString());
    }

    @Test
    void fullWorkflowProducesImageAndNumbers() throws Exception {
        McpSchema.CallToolResult created = call("create_simulation", Map.of("domain_width_m", 4.0,
                "domain_height_m", 3.0, "f_max_hz", 500.0, "boundary", "rigid"));
        assertTrue(ok(created), created.toString());
        String id = (String) text(created).get("simulation_id");
        assertNotNull(id);

        assertTrue(ok(call("add_geometry", Map.of("simulation_id", id, "shape", "rect", "x", 2.0,
                "y", 0.5, "width", 0.1, "height", 1.5, "material", "concrete"))));
        assertTrue(ok(call("add_source", Map.of("simulation_id", id, "type", "point", "x", 1.0,
                "y", 1.5, "wavelet", "ricker", "frequency_hz", 200.0))));
        assertTrue(ok(call("add_probe", Map.of("simulation_id", id, "x", 3.0, "y", 1.5))));

        McpSchema.CallToolResult run = call("run_simulation", Map.of("simulation_id", id, "duration_s", 0.02));
        assertTrue(ok(run), run.toString());
        assertTrue(((Number) text(run).get("pressure_max")).doubleValue() > 0);

        McpSchema.CallToolResult img = call("inspect_field", Map.of("simulation_id", id, "field", "pressure"));
        assertTrue(ok(img), img.toString());
        assertEquals(1, img.content().stream().filter(McpSchema.ImageContent.class::isInstance).count());
        assertEquals(1, img.content().stream().filter(McpSchema.TextContent.class::isInstance).count());
        McpSchema.ImageContent ic = (McpSchema.ImageContent) img.content().stream()
                .filter(McpSchema.ImageContent.class::isInstance).findFirst().orElseThrow();
        assertEquals("image/png", ic.mimeType());
        byte[] png = Base64.getDecoder().decode(ic.data());
        assertEquals((byte) 0x89, png[0]);
        assertEquals('P', png[1]);

        McpSchema.CallToolResult probe = call("get_probe_data", Map.of("simulation_id", id));
        assertTrue(ok(probe), probe.toString());

        assertTrue(ok(call("delete_simulation", Map.of("simulation_id", id))));
    }

    @Test
    void errorsAreReportedAsToolErrors() {
        McpSchema.CallToolResult r = call("run_simulation", Map.of("simulation_id", "nope", "steps", 10));
        assertFalse(ok(r));
        String msg = ((McpSchema.TextContent) r.content().get(0)).text();
        assertTrue(msg.toLowerCase().contains("simulation"), msg);

        assertFalse(ok(call("create_simulation", Map.of("domain_width_m", -1.0, "domain_height_m", 3.0,
                "f_max_hz", 500.0))));
        assertFalse(ok(call("create_simulation", Map.of("domain_width_m", 1.0, "domain_height_m", 1.0,
                "f_max_hz", 500.0, "mode", "em"))));
    }

    @Test
    void rmsWithoutAccumulationIsAnError() throws Exception {
        String id = (String) text(call("create_simulation", Map.of("domain_width_m", 2.0, "domain_height_m", 2.0,
                "f_max_hz", 300.0))).get("simulation_id");
        assertFalse(ok(call("inspect_field", Map.of("simulation_id", id, "field", "rms"))));
        call("delete_simulation", Map.of("simulation_id", id));
    }
}
