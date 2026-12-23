package com.agenttrust.web;

import static org.assertj.core.api.Assertions.*;

import java.net.StandardProtocolFamily;
import java.net.UnixDomainSocketAddress;
import java.nio.ByteBuffer;
import java.nio.channels.SocketChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import org.apache.catalina.startup.Tomcat;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

class HostCaddyConnectorTest {
    @Test
    @Timeout(20)
    void acceptsHttpOnSocketAndProtectsOtherFiles(@TempDir Path temp) throws Exception {
        Path dir = Files.createDirectory(temp.resolve("run"));
        Files.setPosixFilePermissions(dir, PosixFilePermissions.fromString("rwxr-xr-x"));
        Path socket = dir.resolve("api.sock");
        Files.writeString(socket, "keep");
        assertThatThrownBy(() -> HostCaddyConnector.connector(socket)).isInstanceOf(IllegalStateException.class);
        assertThat(Files.readString(socket)).isEqualTo("keep");
        Files.delete(socket);
        var tomcat = new Tomcat();
        tomcat.setBaseDir(temp.resolve("tomcat").toString());
        tomcat.addContext("", temp.toString());
        tomcat.setConnector(HostCaddyConnector.connector(socket));
        try {
            tomcat.start();
            try (var client = SocketChannel.open(StandardProtocolFamily.UNIX)) {
                client.connect(UnixDomainSocketAddress.of(socket));
                client.write(
                        ByteBuffer.wrap("GET / HTTP/1.1\r\nHost: localhost\r\nConnection: close\r\n\r\n".getBytes()));
                assertThat(new String(java.nio.channels.Channels.newInputStream(client)
                                .readNBytes(12)))
                        .startsWith("HTTP/1.1 404");
            }
        } finally {
            tomcat.stop();
            tomcat.destroy();
        }
    }
}
