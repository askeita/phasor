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

    public static void main(String[] args) throws Exception {
        System.setProperty("java.awt.headless", "true");
        Locale.setDefault(Locale.ROOT);

        SessionManager sessions = new SessionManager(SessionManager.Config.fromEnvironment());
        PhasorTools tools = new PhasorTools(sessions);

        Integer httpPort = httpPort(args);
        if (httpPort != null) {
            String host = option(args, "--host", System.getenv("PHASOR_HTTP_HOST"), "127.0.0.1");
            if (!host.equals("127.0.0.1") && !host.equals("localhost") && !host.equals("::1")) {
                LOG.warn("Listening on {} without authentication: anyone who can reach the port can run "
                        + "simulations. Put it behind a reverse proxy that authenticates.", host);
            }
            HttpTransportLauncher http = HttpTransportLauncher.start(host, httpPort, tools, INSTRUCTIONS);
            Runtime.getRuntime().addShutdownHook(new Thread(() -> {
                http.close();
                sessions.close();
            }));
            LOG.info("Phasor MCP server ready ({} tools) on http://{}:{}{}", tools.all().size(), host, http.port(),
                    HttpTransportLauncher.ENDPOINT);
            http.await();
            return;
        }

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

    /** Port from {@code --http [port]} / {@code --http=port} or PHASOR_HTTP_PORT; null means stdio. */
    private static Integer httpPort(String[] args) {
        for (int i = 0; i < args.length; i++) {
            String a = args[i];
            if (a.equals("--http")) {
                boolean hasValue = i + 1 < args.length && !args[i + 1].startsWith("--");
                return parsePort(hasValue ? args[i + 1] : System.getenv().getOrDefault("PHASOR_HTTP_PORT", "8080"));
            } else if (a.startsWith("--http=")) {
                return parsePort(a.substring("--http=".length()));
            }
        }
        String env = System.getenv("PHASOR_HTTP_PORT");
        return env == null || env.isBlank() ? null : parsePort(env);
    }

    private static int parsePort(String s) {
        try {
            int port = Integer.parseInt(s.trim());
            if (port < 0 || port > 65535) {
                throw new NumberFormatException();
            }
            return port;
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("invalid HTTP port '" + s + "'");
        }
    }

    private static String option(String[] args, String name, String env, String fallback) {
        for (int i = 0; i < args.length; i++) {
            if (args[i].equals(name) && i + 1 < args.length) {
                return args[i + 1];
            } else if (args[i].startsWith(name + "=")) {
                return args[i].substring(name.length() + 1);
            }
        }
        return env == null || env.isBlank() ? fallback : env;
    }

    static final String INSTRUCTIONS = """
            Phasor is a deterministic 2D wave-physics sandbox (finite-difference time-domain). Use it instead of \
            estimating wave behaviour. Workflow: create_simulation -> add_geometry / add_source / add_probe -> \
            run_simulation -> inspect_field (image + numbers) and get_probe_data (spectra). Units are SI; x points \
            right, y points up, origin lower-left. For steady-state patterns (standing waves, shadow zones) use a \
            sine source, run until waves have crossed the domain several times, then run with \
            reset_accumulators=true and inspect rms / rms_db. For room modes or delays use a ricker pulse and \
            probes. Delete simulations you no longer need.""";
}
