package io.github.askeita.phasor.mcp;

import io.github.askeita.phasor.session.SessionManager;
import io.modelcontextprotocol.json.McpJsonDefaults;
import io.modelcontextprotocol.server.McpServer;
import io.modelcontextprotocol.server.McpSyncServer;
import io.modelcontextprotocol.server.transport.StdioServerTransportProvider;
import io.modelcontextprotocol.spec.McpSchema;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;

/**
 * Entry point: serves the Phasor tools over stdio. stdout carries only JSON-RPC, so all logging goes to stderr.
 */
public final class McpServerMain {

    private static final Logger LOG = LoggerFactory.getLogger(McpServerMain.class);

    private McpServerMain() {
    }

    public static void main(String[] args) throws InterruptedException {
        System.setProperty("java.awt.headless", "true");
        Locale.setDefault(Locale.ROOT);

        SessionManager sessions = new SessionManager(SessionManager.Config.fromEnvironment());
        PhasorTools tools = new PhasorTools(sessions);

        CountDownLatch inputClosed = new CountDownLatch(1);
        InputStream in = new FilterInputStream(System.in) {
            @Override
            public int read() throws IOException {
                int b = super.read();
                if (b < 0) {
                    inputClosed.countDown();
                }
                return b;
            }

            @Override
            public int read(byte[] buf, int off, int len) throws IOException {
                int n = super.read(buf, off, len);
                if (n < 0) {
                    inputClosed.countDown();
                }
                return n;
            }
        };
        StdioServerTransportProvider transport = new StdioServerTransportProvider(McpJsonDefaults.getMapper(), in,
                System.out);
        McpSyncServer server = McpServer.sync(transport)
                .serverInfo("phasor", "0.1.0")
                .capabilities(McpSchema.ServerCapabilities.builder().tools(false).build())
                .instructions(INSTRUCTIONS)
                .tools(tools.all().stream().map(ToolDef::toSpec).toList())
                .build();

        LOG.info("Phasor MCP server ready ({} tools) on stdio", tools.all().size());
        inputClosed.await();
        LOG.info("stdin closed, shutting down");
        server.close();
        sessions.close();
        System.exit(0);
    }

    private static final String INSTRUCTIONS = """
            Phasor is a deterministic 2D wave-physics sandbox (finite-difference time-domain). Use it instead of \
            estimating wave behaviour. Workflow: create_simulation -> add_geometry / add_source / add_probe -> \
            run_simulation -> inspect_field (image + numbers) and get_probe_data (spectra). Units are SI; x points \
            right, y points up, origin lower-left. For steady-state patterns (standing waves, shadow zones) use a \
            sine source, run until waves have crossed the domain several times, then run with \
            reset_accumulators=true and inspect rms / rms_db. For room modes or delays use a ricker pulse and \
            probes. Delete simulations you no longer need.""";
}
