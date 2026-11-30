package io.github.askeita.phasor.mcp;

import io.modelcontextprotocol.json.McpJsonDefaults;
import io.modelcontextprotocol.server.McpServer;
import io.modelcontextprotocol.server.McpSyncServer;
import io.modelcontextprotocol.server.transport.HttpServletStreamableServerTransportProvider;
import io.modelcontextprotocol.spec.McpSchema;
import org.apache.catalina.Context;
import org.apache.catalina.LifecycleException;
import org.apache.catalina.Wrapper;
import org.apache.catalina.connector.Connector;
import org.apache.catalina.startup.Tomcat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;

/** Serves the Phasor tools over MCP Streamable HTTP using an embedded Tomcat. */
public final class HttpTransportLauncher implements AutoCloseable {

    public static final String ENDPOINT = "/mcp";

    private final Tomcat tomcat;
    private final McpSyncServer server;
    private final Path baseDir;
    private final int port;

    private HttpTransportLauncher(Tomcat tomcat, McpSyncServer server, Path baseDir, int port) {
        this.tomcat = tomcat;
        this.server = server;
        this.baseDir = baseDir;
        this.port = port;
    }

    /** Starts the server; pass port 0 to pick a free port (see {@link #port()}). */
    public static HttpTransportLauncher start(String host, int port, PhasorTools tools, String instructions)
            throws IOException, LifecycleException {
        HttpServletStreamableServerTransportProvider provider = HttpServletStreamableServerTransportProvider.builder()
                .jsonMapper(McpJsonDefaults.getMapper())
                .mcpEndpoint(ENDPOINT)
                .keepAliveInterval(Duration.ofSeconds(30))
                .build();
        McpSyncServer server = McpServer.sync(provider)
                .serverInfo("phasor", "0.1.0")
                .capabilities(McpSchema.ServerCapabilities.builder().tools(false).build())
                .instructions(instructions)
                .tools(tools.all().stream().map(ToolDef::toSpec).toList())
                .build();

        Path baseDir = Files.createTempDirectory("phasor-tomcat");
        Tomcat tomcat = new Tomcat();
        tomcat.getServer().setPort(-1);
        tomcat.setBaseDir(baseDir.toString());
        Connector connector = new Connector();
        connector.setPort(port);
        connector.setProperty("address", host);
        tomcat.getService().addConnector(connector);
        tomcat.setConnector(connector);
        Context ctx = tomcat.addContext("", baseDir.toString());
        Wrapper wrapper = Tomcat.addServlet(ctx, "mcp", provider);
        wrapper.setAsyncSupported(true);
        ctx.addServletMappingDecoded(ENDPOINT, "mcp");
        tomcat.start();
        return new HttpTransportLauncher(tomcat, server, baseDir, connector.getLocalPort());
    }

    public int port() {
        return port;
    }

    public void await() {
        tomcat.getServer().await();
    }

    @Override
    public void close() {
        try {
            server.close();
            tomcat.stop();
            tomcat.destroy();
        } catch (LifecycleException e) {
            throw new IllegalStateException(e);
        } finally {
            try (var files = Files.walk(baseDir)) {
                files.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
            } catch (IOException ignored) {
                // temp dir cleanup is best effort
            }
        }
    }
}
