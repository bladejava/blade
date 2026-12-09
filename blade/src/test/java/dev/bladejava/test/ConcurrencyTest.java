package dev.bladejava.test;

import dev.bladejava.Db;
import dev.bladejava.Read;
import dev.bladejava.internal.boot.Server;
import dev.bladejava.Write;
import org.junit.jupiter.api.Test;

import java.io.BufferedInputStream;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.TreeSet;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static dev.bladejava.Who.EVERYONE;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ConcurrencyTest {

    @Test
    void multipleReadsRunConcurrently() throws Exception {
        CountDownLatch bothEntered = new CountDownLatch(2);
        Object app = new Object() {
            @Read(value = EVERYONE, about = "Wait until two reads overlap")
            public boolean overlapRead() throws InterruptedException {
                bothEntered.countDown();
                return bothEntered.await(5, TimeUnit.SECONDS);
            }
        };

        try (var server = Server.start(app);
             ExecutorService pool = Executors.newFixedThreadPool(2)) {
            Future<TestSupport.RawResponse> f1 = pool.submit(() -> TestSupport.get(server.port(), "/api/concurrencyTest/overlapRead"));
            Future<TestSupport.RawResponse> f2 = pool.submit(() -> TestSupport.get(server.port(), "/api/concurrencyTest/overlapRead"));

            TestSupport.RawResponse r1 = f1.get(10, TimeUnit.SECONDS);
            TestSupport.RawResponse r2 = f2.get(10, TimeUnit.SECONDS);
            assertEquals(200, r1.status, r1.body());
            assertEquals(200, r2.status, r2.body());
            assertTrue(TestSupport.Json.asBool(r1.json()), "First read should run in parallel with second read");
            assertTrue(TestSupport.Json.asBool(r2.json()), "Second read should run in parallel with first read");
        }
    }

    /** The contract's gate: each reads the counter and then writes it, all at the same moment. */
    @Test
    void sixtyFourCallersCountWithoutLosingOne() throws Exception {
        Object app = new Object() {
            @Write(EVERYONE)
            int count() {
                int next = Db.one(int.class, "select number from counter") + 1;
                Db.run("update counter set number = ?", next);
                return next;
            }
        };
        int callers = 64;
        int calls = 20;
        var start = new CountDownLatch(1);
        try (var server = Server.make("create table counter(number int not null); insert into counter values(0)").startAndDrop(app);
             var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var answers = new ArrayList<Future<List<String>>>();
            for (int caller = 0; caller < callers; caller++) {
                answers.add(pool.submit(() -> {
                    start.await();
                    var mine = new ArrayList<String>();
                    for (int i = 0; i < calls; i++) mine.add(TestSupport.postJson(server.port(), "/api/concurrencyTest/count", "{}").body());
                    return mine;
                }));
            }
            start.countDown();
            var numbers = new TreeSet<Integer>();
            for (var answer : answers) answer.get(60, TimeUnit.SECONDS).forEach(number -> numbers.add(Integer.valueOf(number)));
            assertEquals(callers * calls, numbers.size());
            assertEquals(callers * calls, numbers.last());
        }
    }

    /** More slow clients than there are connections for reading. */
    @Test
    void aClientThatDoesNotReadItsAnswerHoldsUpNobody() throws Exception {
        var answered = new CountDownLatch(10);
        Object app = new Object() {
            @Read(value = EVERYONE, about = "More than the socket buffers hold")
            public List<String> big() {
                answered.countDown();
                return Collections.nCopies(60_000, "x".repeat(90));
            }

            @Read(value = EVERYONE, about = "Answer")
            public int small() { return 1; }
        };
        var slow = new ArrayList<Socket>();
        try (var server = Server.start(app)) {
            for (int i = 0; i < 10; i++) {
                var socket = new Socket("127.0.0.1", server.port());
                slow.add(socket);
                socket.setSoTimeout(15_000);
                socket.getOutputStream().write(("GET /api/concurrencyTest/big HTTP/1.1\r\nHost: 127.0.0.1:" + server.port()
                        + "\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.ISO_8859_1));
            }
            assertTrue(answered.await(10, TimeUnit.SECONDS), "a slow client holds a connection to the database");
            assertEquals("1", TestSupport.get(server.port(), "/api/concurrencyTest/small").body());
            var answer = TestSupport.readHttpResponse(new BufferedInputStream(slow.getFirst().getInputStream()));
            assertEquals(60_000, answer.jsonArray().size());
        } finally {
            for (var socket : slow) socket.close();
        }
    }
}
