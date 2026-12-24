package de.pocketcloud.bridge.util;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;

class ConsoleErrorReporterTest {

    @Test
    void reportsErrorsOfEveryLoggerWithStackTrace() {
        List<String> sent = new CopyOnWriteArrayList<>(); // PowerNukkitX's log4j2.xml logs on another thread
        ConsoleErrorReporter reporter = new ConsoleErrorReporter(16_000, () -> true, sent::add);
        Logger plugin = LogManager.getLogger("some.other.Plugin");
        reporter.install();
        plugin.warn("only a warning");
        plugin.error("x".repeat(50_000), new IllegalStateException("outer", new NullPointerException("inner")));
        reporter.uninstall();
        plugin.error("after uninstall");

        assertEquals(1, sent.size());
        assertTrue(sent.getFirst().length() <= 16_003);
        assertTrue(sent.getFirst().contains("java.lang.IllegalStateException: outer"));
        assertTrue(sent.getFirst().contains("Caused by: java.lang.NullPointerException: inner"));
    }

    @Test
    void waitsUntilTheCloudIsReady() {
        List<String> sent = new ArrayList<>();
        AtomicBoolean ready = new AtomicBoolean(false);
        ErrorQueue queue = new ErrorQueue(ready::get, sent::add);
        queue.add("a", 100_000);
        queue.add("b", 100_000);
        assertEquals(List.of(), sent);
        ready.set(true);
        queue.flush();
        assertEquals(List.of("a", "b"), sent);
    }

    @Test
    void doesNotFloodTheCloud() {
        List<String> sent = new ArrayList<>();
        ErrorQueue queue = new ErrorQueue(() -> true, sent::add);
        for (int i = 0; i < 50; i++) queue.add("same", 100_000);
        assertEquals(List.of("same"), sent);

        for (int i = 0; i < 50; i++) queue.add("different " + i, 100_000);
        assertEquals(ErrorQueue.MAX_PER_WINDOW, sent.size());

        queue.add("same", 100_000 + ErrorQueue.WINDOW_MILLIS);
        assertEquals(ErrorQueue.MAX_PER_WINDOW + 1, sent.size());
        assertTrue(sent.getLast().startsWith("same\n(31 "));
    }
}
