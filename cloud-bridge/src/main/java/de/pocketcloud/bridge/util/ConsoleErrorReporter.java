package de.pocketcloud.bridge.util;

import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.LoggerContext;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.apache.logging.log4j.core.config.Property;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/**
 * Passes every error the server logs (server software and all plugins) on to the cloud.
 * PowerNukkitX and WaterdogPE both log through log4j2, so one appender at the root logger sees everything.
 */
public final class ConsoleErrorReporter extends AbstractAppender {

    private static final int MAX_MESSAGE = 2_000;

    private final LoggerContext context = (LoggerContext) LogManager.getContext(LoggerContext.class.getClassLoader(), false);
    private final int maxLength;
    private final ErrorQueue queue;

    public ConsoleErrorReporter(int maxLength, BooleanSupplier ready, Consumer<String> sender) {
        super("PocketCloudErrors", null, null, true, Property.EMPTY_ARRAY);
        this.maxLength = maxLength;
        this.queue = new ErrorQueue(ready, sender);
    }

    public void install() {
        start();
        context.getRootLogger().addAppender(this);

        // without a handler Java prints exceptions of other threads to stderr only, past the logger
        if (Thread.getDefaultUncaughtExceptionHandler() == null) {
            Thread.setDefaultUncaughtExceptionHandler((thread, t) ->
                    context.getRootLogger().error("Uncaught exception in thread {}", thread.getName(), t));
        }
    }

    public void uninstall() {
        // PowerNukkitX logs asynchronously: the error that caused this shutdown may still be on its way here
        try {
            Thread.sleep(250);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        context.getRootLogger().removeAppender(this);
        stop();
    }

    /** Sends what was logged while the cloud was not reachable. */
    public void flush() {
        queue.flush();
    }

    @Override
    public void append(LogEvent event) {
        if (!event.getLevel().isMoreSpecificThan(Level.ERROR)) return;
        queue.add(format(event), System.currentTimeMillis());
    }

    private String format(LogEvent event) {
        String message = "[" + event.getThreadName() + "] " + event.getMessage().getFormattedMessage();
        Throwable thrown = event.getThrown();
        if (thrown == null) return cut(message, maxLength);

        // the message can be a whole thread dump: keep room for the stack trace
        StringWriter trace = new StringWriter();
        thrown.printStackTrace(new PrintWriter(trace));
        return cut(cut(message, MAX_MESSAGE) + "\n" + trace.toString().stripTrailing(), maxLength);
    }

    private static String cut(String text, int max) {
        return text.length() <= max ? text : text.substring(0, max) + "...";
    }
}
