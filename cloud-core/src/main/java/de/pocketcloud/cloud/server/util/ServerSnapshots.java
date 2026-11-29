package de.pocketcloud.cloud.server.util;

import de.pocketcloud.api.component.server.ICloudServer;
import de.pocketcloud.cloud.PocketCloud;
import de.pocketcloud.cloud.console.log.CloudLogger;
import de.pocketcloud.cloud.server.CloudServer;
import de.pocketcloud.cloud.util.PocketCloudPaths;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/**
 * Snapshots of static servers: zips of the server folder in {@code storage/snapshots/<server>/}, on the node that runs
 * the server. The newest {@link #KEEP} are kept. A restore stops the server, swaps its folder and starts it again; a
 * start of that server waits until the swap is done ({@link #awaitRestore}).
 */
public final class ServerSnapshots {

    public static final int KEEP = 5;
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss");
    private static final long SAVE_WAIT_MS = 3_000;
    private static final long STOP_WAIT_MS = 120_000;

    /** server → what runs for it right now ("creating", "restoring") */
    private static final Map<String, String> busy = new ConcurrentHashMap<>();
    private static final Map<String, ReentrantLock> restoreLocks = new ConcurrentHashMap<>();

    private ServerSnapshots() {
    }

    public static Path directory(String server) {
        return PocketCloudPaths.storage().with("snapshots").with(server).asPath();
    }

    public static Optional<String> busy(String server) {
        return Optional.ofNullable(busy.get(server));
    }

    /** Snapshot zips, newest first. */
    public static List<Path> list(String server) throws IOException {
        Path dir = directory(server);
        if (!Files.isDirectory(dir)) return List.of();
        try (Stream<Path> files = Files.list(dir)) {
            return files.filter(p -> p.getFileName().toString().endsWith(".zip"))
                    .sorted(Comparator.comparing((Path p) -> p.getFileName().toString()).reversed()).toList();
        }
    }

    /** Starts a snapshot in the background. @return false if something already runs for this server */
    public static boolean create(CloudServer server) {
        requireStatic(server);
        if (busy.putIfAbsent(server.name(), "creating") != null) return false;
        Thread.ofVirtual().name("snapshot-" + server.name()).start(() -> {
            try {
                // the world on disk is what the server saved last; ask it to save now
                server.dispatch("save-all");
                Thread.sleep(SAVE_WAIT_MS);
                Path dir = directory(server.name());
                Files.createDirectories(dir);
                Path zip = dir.resolve(LocalDateTime.now().format(STAMP) + ".zip");
                Path tmp = dir.resolve(zip.getFileName() + ".tmp");
                zip(server.path(), tmp);
                Files.move(tmp, zip, StandardCopyOption.ATOMIC_MOVE);
                List<Path> all = list(server.name());
                for (Path old : all.subList(Math.min(KEEP, all.size()), all.size())) Files.deleteIfExists(old);
                CloudLogger.get().info("Snapshot §b{} §rof §b{} §rcreated.", zip.getFileName(), server.name());
            } catch (Exception e) {
                CloudLogger.get().warn("Snapshot of §b{} §rfailed§8: §c{}", server.name(), e.getMessage());
            } finally {
                busy.remove(server.name());
            }
        });
        return true;
    }

    /**
     * Restores a snapshot in the background: stops the server, replaces its folder, starts it again.
     * @return false if something already runs for this server
     */
    public static boolean restore(CloudServer server, String snapshot) throws IOException {
        requireStatic(server);
        if (!snapshot.matches("[0-9_-]+\\.zip")) throw new IllegalArgumentException("Invalid snapshot name.");
        Path zip = directory(server.name()).resolve(snapshot);
        if (!Files.isRegularFile(zip)) throw new NoSuchFileException("Snapshot " + snapshot + " does not exist.");
        if (busy.putIfAbsent(server.name(), "restoring") != null) return false;
        String name = server.name();
        UUID uuid = server.uuid();
        Path target = server.path().toAbsolutePath().normalize();
        ReentrantLock lock = restoreLocks.computeIfAbsent(name, _ -> new ReentrantLock());
        Thread.ofVirtual().name("snapshot-restore-" + name).start(() -> {
            lock.lock();
            try {
                CloudLogger.get().info("Restoring §b{} §rfrom snapshot §b{}§r...", name, snapshot);
                PocketCloud.instance().servers().stop(name, false);
                long until = System.currentTimeMillis() + STOP_WAIT_MS;
                while (running(uuid)) {
                    if (System.currentTimeMillis() > until) throw new IOException("the server did not stop");
                    TimeUnit.SECONDS.sleep(1);
                }
                Path staging = target.resolveSibling("." + name + ".restore");
                Path old = target.resolveSibling("." + name + ".old");
                deleteTree(staging);
                // an .old folder here means an earlier restore failed between the two moves: it is the only copy
                if (Files.exists(old) && !Files.exists(target)) Files.move(old, target, StandardCopyOption.ATOMIC_MOVE);
                deleteTree(old);
                unzip(zip, staging);
                if (Files.exists(target)) Files.move(target, old, StandardCopyOption.ATOMIC_MOVE);
                try {
                    Files.move(staging, target, StandardCopyOption.ATOMIC_MOVE);
                } catch (IOException e) {
                    if (Files.exists(old) && !Files.exists(target)) Files.move(old, target, StandardCopyOption.ATOMIC_MOVE);
                    throw e;
                }
                deleteTree(old);
                CloudLogger.get().info("§b{} §rwas restored from §b{}§r.", name, snapshot);
            } catch (Exception e) {
                CloudLogger.get().warn("Restore of §b{} §rfailed§8: §c{}", name, e.getMessage());
            } finally {
                lock.unlock();
                busy.remove(name);
            }
            // autoStart brings it back by itself; otherwise start it here
            var template = server.template();
            if (!template.settings().autoStart() && PocketCloud.instance().servers().get(name).isEmpty())
                PocketCloud.instance().servers().start(template, 1);
        });
        return true;
    }

    /** Called before a server is prepared: waits while its folder is being restored. */
    public static void awaitRestore(String server) {
        ReentrantLock lock = restoreLocks.get(server);
        if (lock == null) return;
        lock.lock();
        lock.unlock();
    }

    private static boolean running(UUID uuid) {
        return PocketCloud.instance().servers().getAll().stream().map(ICloudServer::uuid).anyMatch(uuid::equals);
    }

    private static void requireStatic(CloudServer server) {
        if (!server.template().settings().staticServers())
            throw new IllegalArgumentException("Only static servers have snapshots (other servers start from their template).");
    }

    // ------------------------------------------------------------------ zip

    static void zip(Path source, Path zip) throws IOException {
        Path root = source.toAbsolutePath().normalize();
        try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(zip)); Stream<Path> walk = Files.walk(root)) {
            for (Path p : walk.toList()) {
                if (p.equals(root) || Files.isSymbolicLink(p)) continue;
                String entry = root.relativize(p).toString().replace('\\', '/') + (Files.isDirectory(p) ? "/" : "");
                out.putNextEntry(new ZipEntry(entry));
                if (Files.isRegularFile(p)) {
                    try (InputStream in = Files.newInputStream(p)) {
                        in.transferTo(out);
                    } catch (IOException e) {
                        // a file the server holds open exclusively (e.g. a lock file) is skipped
                        CloudLogger.get().debug("Snapshot skipped {}: {}", entry, e.getMessage());
                    }
                }
                out.closeEntry();
            }
        }
    }

    static void unzip(Path zip, Path target) throws IOException {
        Path root = target.toAbsolutePath().normalize();
        Files.createDirectories(root);
        try (ZipInputStream in = new ZipInputStream(Files.newInputStream(zip))) {
            for (ZipEntry e; (e = in.getNextEntry()) != null; ) {
                Path p = root.resolve(e.getName()).normalize();
                if (!p.startsWith(root)) throw new IOException("Invalid entry " + e.getName());
                if (e.isDirectory()) {
                    Files.createDirectories(p);
                } else {
                    Files.createDirectories(p.getParent());
                    try (OutputStream out = Files.newOutputStream(p)) {
                        in.transferTo(out);
                    }
                }
            }
        }
    }

    private static void deleteTree(Path dir) throws IOException {
        if (!Files.exists(dir)) return;
        try (Stream<Path> walk = Files.walk(dir)) {
            for (Path p : walk.sorted(Comparator.reverseOrder()).toList()) Files.delete(p);
        }
    }
}
