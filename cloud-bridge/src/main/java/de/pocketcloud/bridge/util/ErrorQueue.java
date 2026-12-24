package de.pocketcloud.bridge.util;

import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.Queue;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/**
 * Holds console errors until the cloud can receive them. An error that is thrown every tick must not flood
 * the cloud: per minute each error is sent once, and at most {@value #MAX_PER_WINDOW} different ones.
 */
final class ErrorQueue {

    static final int MAX_PER_WINDOW = 20;
    static final int MAX_WAITING = 100;
    static final long WINDOW_MILLIS = 60_000;

    private final Queue<String> waiting = new ArrayDeque<>();
    private final Set<String> seen = new HashSet<>();
    private final BooleanSupplier ready;
    private final Consumer<String> sender;
    private long windowStart = 0;
    private int skipped = 0;

    ErrorQueue(BooleanSupplier ready, Consumer<String> sender) {
        this.ready = ready;
        this.sender = sender;
    }

    synchronized void add(String error, long now) {
        if (now - windowStart >= WINDOW_MILLIS) {
            windowStart = now;
            seen.clear();
        }

        if (waiting.size() >= MAX_WAITING || seen.contains(error) || seen.size() >= MAX_PER_WINDOW) {
            skipped++;
            return;
        }

        seen.add(error);
        waiting.add(skipped == 0 ? error : error + "\n(" + skipped + " repeated or further errors before this one were not sent)");
        skipped = 0;
        flush();
    }

    synchronized void flush() {
        while (!waiting.isEmpty() && ready.getAsBoolean()) sender.accept(waiting.poll());
    }
}
