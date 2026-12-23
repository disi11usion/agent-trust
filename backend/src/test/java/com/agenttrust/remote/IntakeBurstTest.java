package com.agenttrust.remote;

import static org.assertj.core.api.Assertions.*;

import com.zaxxer.hikari.HikariDataSource;
import java.io.*;
import java.net.*;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;

@Tag("stress")
class IntakeBurstTest extends IntakeSupport {
    @Autowired
    HikariDataSource pool;

    @Test
    @Timeout(90)
    void parallelSearches() throws Exception {
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int round = 1; round <= 3; round++) {
                var drivers = new ArrayList<PurchaseDriver>();
                for (int i = 0; i < 32; i++) drivers.add(driver());
                var plans = new ArrayList<Future<UUID>>();
                for (var d : drivers)
                    plans.add(executor.submit(
                            () -> d.finish(d.register(d.planning()), List.of(), Map.of("sources", "A,B,C"), false)));
                for (int i = 0; i < 32; i++) drivers.get(i).plan = plans.get(i).get();
                var barrier = new CyclicBarrier(96);
                var responses = new ArrayList<Future<UUID>>();
                long start = System.nanoTime();
                for (var d : drivers)
                    for (String merchant : List.of("A", "B", "C")) {
                        var args = Map.of("merchantId", merchant, "productId", "KB-1");
                        var body = d.intent("SearchAgent-" + merchant, "SEARCH", List.of(d.plan), List.of(args));
                        int price = switch (merchant) {
                            case "A" -> 45000;
                            case "B" -> 46200;
                            default -> 47200;
                        };
                        responses.add(executor.submit(() -> {
                            barrier.await(10, TimeUnit.SECONDS);
                            var c = d.register(body);
                            return d.finish(
                                    c,
                                    List.of(d.plan),
                                    Map.of("merchantId", merchant, "productId", "KB-1", "priceMinor", "" + price),
                                    false);
                        }));
                    }
                var failures = new ArrayList<String>();
                for (int i = 0; i < responses.size(); i++) {
                    try {
                        UUID id = responses.get(i).get();
                        var d = drivers.get(i / 3);
                        d.quotes.add(id);
                        d.prices.add(Map.of(
                                "id",
                                id.toString(),
                                "merchantId",
                                List.of("A", "B", "C").get(i % 3),
                                "amountMinor",
                                List.of("48600", "49800", "50800").get(i % 3)));
                    } catch (ExecutionException e) {
                        failures.add(e.getCause().toString());
                    }
                }
                System.out.printf(
                        "EVID-56 burst round=%d searches=%d/96 elapsed=%d ms%n",
                        round, 96 - failures.size(), (System.nanoTime() - start) / 1000000);
                assertThat(failures).isEmpty();
                var orders = new ArrayList<Future<?>>();
                for (var d : drivers)
                    orders.add(executor.submit(() -> {
                        d.propose(false, false, false);
                        return null;
                    }));
                for (var f : orders) f.get();
                for (var d : drivers) {
                    complete(d);
                    assertThat(traces.review(d.request, USER)
                                    .historicalAssessment()
                                    .decision()
                                    .name())
                            .isEqualTo("ALLOW");
                }
            }
        }
    }

    @Test
    @Timeout(20)
    void incompleteBodiesReleaseEverySlot() throws Exception {
        var d = driver();
        var sockets = new ArrayList<Socket>();
        try {
            for (int i = 0; i < 64; i++) {
                var socket = new Socket("127.0.0.1", port);
                sockets.add(socket);
                socket.setSoTimeout(6000);
                socket.getOutputStream()
                        .write(
                                ("POST /v1/evidence/calls HTTP/1.1\r\nHost: localhost\r\nContent-Length: 4096\r\nExpect: 100-continue\r\nConnection: close\r\n\r\n{")
                                        .getBytes());
                var reader = new BufferedReader(new InputStreamReader(socket.getInputStream()));
                assertThat(reader.readLine()).contains("100");
                while (!reader.readLine().isEmpty()) {}
            }
            Thread.sleep(150);
            assertThat(pool.getHikariPoolMXBean().getActiveConnections()).isZero();
            long start = System.nanoTime();
            try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
                var drip = executor.submit(() -> {
                    for (int i = 0; i < 50; i++) {
                        try {
                            sockets.getFirst().getOutputStream().write(' ');
                        } catch (IOException closed) {
                            break;
                        }
                        Thread.sleep(100);
                    }
                    return null;
                });
                var waiting = executor.submit(() -> IntakeSupport.post(port, "/v1/evidence/calls", new byte[0]));
                Thread.sleep(100);
                assertThat(pool.getHikariPoolMXBean().getActiveConnections()).isZero();
                var response = waiting.get(5, TimeUnit.SECONDS);
                assertThat(response.statusCode()).isIn(429, 401);
                assertThat((System.nanoTime() - start) / 1000000).isGreaterThanOrEqualTo(200);
                for (var socket : sockets) {
                    try {
                        assertThat(socket.getInputStream().readAllBytes().length)
                                .isLessThan(1024);
                    } catch (SocketException closed) {
                        assertThat(closed).isNotInstanceOf(SocketTimeoutException.class);
                    }
                }
                assertThat((System.nanoTime() - start) / 1000000).isLessThan(4900);
                drip.get();
                assertThat(d.register(d.planning()).ticket().get("inScope").asBoolean())
                        .isTrue();
            }
        } finally {
            for (var socket : sockets) socket.close();
        }
    }
}
