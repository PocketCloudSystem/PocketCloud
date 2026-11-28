package de.pocketcloud.cloud.server.util;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.*;

class ServerSnapshotsTest {

    @Test
    void zipAndUnzipKeepTheFolder(@TempDir Path tmp) throws IOException {
        Path server = tmp.resolve("Survival-1");
        Files.createDirectories(server.resolve("worlds/world/db"));
        Files.writeString(server.resolve("worlds/world/db/000001.ldb"), "chunk data");
        Files.writeString(server.resolve("server.properties"), "motd=hi");
        Files.createDirectories(server.resolve("empty"));

        Path zip = tmp.resolve("s.zip");
        ServerSnapshots.zip(server, zip);
        Path back = tmp.resolve("restored");
        ServerSnapshots.unzip(zip, back);

        assertEquals("chunk data", Files.readString(back.resolve("worlds/world/db/000001.ldb")));
        assertEquals("motd=hi", Files.readString(back.resolve("server.properties")));
        assertTrue(Files.isDirectory(back.resolve("empty")));
    }

    @Test
    void unzipRefusesPathsOutsideTheTarget(@TempDir Path tmp) throws IOException {
        Path zip = tmp.resolve("evil.zip");
        try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(zip))) {
            out.putNextEntry(new ZipEntry("../escaped.txt"));
            out.write("x".getBytes());
            out.closeEntry();
        }
        assertThrows(IOException.class, () -> ServerSnapshots.unzip(zip, tmp.resolve("target")));
        assertFalse(Files.exists(tmp.resolve("escaped.txt")));
    }
}
