package de.pocketcloud.cloud.server.crash;

import de.pocketcloud.cloud.console.ConsoleColor;
import de.pocketcloud.cloud.console.log.CloudLogger;
import de.pocketcloud.cloud.server.CloudServer;
import de.pocketcloud.cloud.util.PocketCloudPaths;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

/** Keeps the errors a server logged next to the crash reports, one file per server run. */
public final class ServerErrorFile {

    private static final long MAX_SIZE = 5 * 1024 * 1024;
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private ServerErrorFile() {}

    public static void append(CloudServer server, String error) {
        Path path = PocketCloudPaths.storage().crashes().server().with(server.name() + "_" + server.uuid() + "_errors.txt").asPath();
        try {
            append(path, error, LocalDateTime.now());
        } catch (IOException e) {
            CloudLogger.get().exception("Unable to write the error file of §b{}§r.", e, server.name());
        }
    }

    static void append(Path path, String error, LocalDateTime time) throws IOException {
        if (Files.exists(path) && Files.size(path) >= MAX_SIZE) return;
        Files.writeString(path, "[" + TIME.format(time) + "] " + ConsoleColor.clean(error) + "\n\n",
                StandardOpenOption.CREATE, StandardOpenOption.APPEND);
    }
}
