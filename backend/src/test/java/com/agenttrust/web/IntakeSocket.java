package com.agenttrust.web;

import java.net.*;
import java.nio.*;
import java.nio.channels.*;
import java.nio.file.*;
import org.springframework.boot.tomcat.servlet.TomcatServletWebServerFactory;
import org.springframework.boot.web.server.WebServerFactoryCustomizer;

/** Mount the real host connector alongside the public TCP connector in tests. */
public class IntakeSocket implements WebServerFactoryCustomizer<TomcatServletWebServerFactory> {
    private final Path socket;

    public IntakeSocket() throws java.io.IOException {
        socket = Files.createTempDirectory("eg").resolve("api.sock");
        socket.getParent().toFile().deleteOnExit();
    }

    @Override
    public void customize(TomcatServletWebServerFactory factory) {
        factory.addAdditionalConnectors(HostCaddyConnector.connector(socket));
    }

    public String post(String path) throws Exception {
        try (var client = SocketChannel.open(StandardProtocolFamily.UNIX)) {
            client.connect(UnixDomainSocketAddress.of(socket));
            client.write(ByteBuffer.wrap(
                    ("POST " + path + " HTTP/1.1\r\nHost: localhost\r\nContent-Length: 0\r\nConnection: close\r\n\r\n")
                            .getBytes()));
            return new String(Channels.newInputStream(client).readNBytes(12));
        }
    }
}
