package de.pocketcloud.cloud.server.crash;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ServerErrorFileTest {

    @Test
    void appendsWithTimeAndStopsAtTheSizeLimit(@TempDir Path dir) throws IOException {
        LocalDateTime time = LocalDateTime.of(2026, 12, 24, 9, 20);
        Path file = dir.resolve("errors.txt");
        ServerErrorFile.append(file, "§cfirst\n\tat a.B", time);
        ServerErrorFile.append(file, "second", time);
        assertEquals("[2026-12-24 09:20:00] first\n\tat a.B\n\n[2026-12-24 09:20:00] second\n\n", Files.readString(file));

        Files.write(file, new byte[5 * 1024 * 1024]);
        ServerErrorFile.append(file, "third", time);
        assertEquals(5 * 1024 * 1024, Files.size(file));
    }
}
