package com.agenttrust.web;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import org.apache.catalina.connector.Connector;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.tomcat.servlet.TomcatServletWebServerFactory;
import org.springframework.boot.web.server.WebServerFactoryCustomizer;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/** The container's TCP connector stays on loopback. Only the host gateway shares this directory. */
@Component
@Profile("demo")
@ConditionalOnProperty(name = "agenttrust.host.caddy", havingValue = "true")
final class HostCaddyConnector implements WebServerFactoryCustomizer<TomcatServletWebServerFactory> {
    @Override
    public void customize(TomcatServletWebServerFactory factory) {
        factory.addAdditionalConnectors(connector(Path.of("/gateway/api.sock")));
    }

    static Connector connector(Path socket) {
        // One API per deployment. A killed JVM can leave a stale socket, never remove other files.
        try {
            if (Files.exists(socket, LinkOption.NOFOLLOW_LINKS)) {
                int mode = (int) Files.getAttribute(socket, "unix:mode", LinkOption.NOFOLLOW_LINKS);
                if ((mode & 0170000) != 0140000) throw new IllegalStateException("Unexpected gateway path");
                Files.delete(socket);
            }
        } catch (IOException ex) {
            throw new IllegalStateException("Cannot reset demo gateway socket", ex);
        }
        var connector = new Connector("org.apache.coyote.http11.Http11NioProtocol");
        connector.setThrowOnFailure(true);
        // Only ubuntu and caddy can traverse the host parent. The container has a mapped group.
        if (!connector.setProperty("unixDomainSocketPath", socket.toString())
                || !connector.setProperty("unixDomainSocketPathPermissions", "rw-rw-rw-")
                || !connector.setProperty("unixDomainSocketParentPermissions", "rwxr-xr-x")
                || !connector.setProperty("maxConnections", "128")
                || !connector.setProperty("maxThreads", "32")
                || !connector.setProperty("connectionTimeout", "10000")) {
            throw new IllegalStateException("Unsupported demo gateway connector");
        }
        return connector;
    }
}
