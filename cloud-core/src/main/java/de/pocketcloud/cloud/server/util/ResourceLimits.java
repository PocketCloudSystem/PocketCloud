package de.pocketcloud.cloud.server.util;

import de.pocketcloud.cloud.PocketCloud;
import de.pocketcloud.cloud.console.log.CloudLogger;
import de.pocketcloud.cloud.server.CloudServer;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Hard CPU and memory limits with Linux cgroups (v2, or v1 with the cpu and memory controllers). Every server of this
 * node gets the group {@code pocketcloud-<node>/<server>}; the group {@code pocketcloud-<node>} caps all servers together (node
 * limit, {@code node.yml}). Limits can be changed while the servers run. Needs root; without it everything is a no-op
 * and {@link #supported()} says why.
 * <p>
 * CPU is in percent of one core (200 = two cores), memory in MB; 0 means no limit. The memory limit is hard: a server
 * above it is killed by the kernel, so keep it above the server's maxMemory (JVM heap plus overhead).
 */
public final class ResourceLimits {

    public record Limits(int cpuPercent, int memoryMb) {
        public static final Limits NONE = new Limits(0, 0);
    }

    private static final Path ROOT = Path.of("/sys/fs/cgroup");
    private static final long PERIOD_US = 100_000;
    private static final boolean V2 = Files.exists(ROOT.resolve("cgroup.controllers"));
    /** server → limits set at runtime; gone when the server stops */
    private static final Map<String, Limits> serverLimits = new ConcurrentHashMap<>();
    private static volatile String unsupported;
    private static volatile boolean nodeApplied;

    private ResourceLimits() {
    }

    /** null if limits work here, otherwise the reason */
    public static String supported() {
        if (unsupported != null) return unsupported;
        try {
            node(""); // creates the groups
            return null;
        } catch (IOException | RuntimeException e) {
            return unsupported = "cgroups are not writable (" + e.getMessage() + "); limits need root on Linux";
        }
    }

    public static Limits server(String name) {
        return serverLimits.getOrDefault(name, Limits.NONE);
    }

    /** Applies the node limits from node.yml (at start and after a change). */
    public static void applyNode() {
        if (supported() != null) return;
        var cfg = PocketCloud.instance().nodeConfig();
        try {
            write(node(""), new Limits(cfg.serversCpuLimit(), cfg.serversMemoryLimitMb()));
        } catch (IOException e) {
            CloudLogger.get().warn("Could not apply the node limits§8: §c{}", e.getMessage());
        }
    }

    /** Puts a started server into its group and applies its limits. */
    public static void attach(CloudServer server, long pid) {
        if (supported() != null) return;
        if (!nodeApplied) {
            nodeApplied = true;
            applyNode();
        }
        try {
            Path group = node(server.name());
            write(group, server(server.name()));
            for (Path g : hierarchies(group)) Files.writeString(g.resolve("cgroup.procs"), Long.toString(pid));
        } catch (IOException e) {
            CloudLogger.get().warn("Could not put §b{} §rinto its cgroup§8: §c{}", server.name(), e.getMessage());
        }
    }

    /** Changes the limits of a running server of this node. */
    public static void setServer(CloudServer server, Limits limits) throws IOException {
        String reason = supported();
        if (reason != null) throw new IOException(reason);
        if (limits.equals(Limits.NONE)) serverLimits.remove(server.name());
        else serverLimits.put(server.name(), limits);
        write(node(server.name()), limits);
    }

    public static void detach(String server) {
        serverLimits.remove(server);
        if (supported() != null) return;
        for (Path g : hierarchies(base().resolve(server))) {
            try {
                Files.deleteIfExists(g);
            } catch (IOException ignored) {
                // still has a process (it is exiting); the group is reused when a server gets the same name
            }
        }
    }

    // ------------------------------------------------------------------ cgroup files

    /** {@code pocketcloud} (empty name) or {@code pocketcloud/<server>}, created in every hierarchy. */
    private static Path node(String server) throws IOException {
        Path group = server.isEmpty() ? base() : base().resolve(server);
        if (V2) {
            enable(ROOT);
            Files.createDirectories(group);
            if (server.isEmpty()) enable(group);
        } else {
            for (Path g : hierarchies(group)) Files.createDirectories(g);
        }
        return group;
    }

    /** One group per node, so two nodes on one machine keep their own limits. */
    private static Path base() {
        String group = "pocketcloud-" + PocketCloud.instance().nodeConfig().name();
        return V2 ? ROOT.resolve(group) : ROOT.resolve("cpu").resolve(group);
    }

    /** v1 keeps cpu and memory in separate trees; the path is given in the cpu tree. */
    private static Path[] hierarchies(Path cpuGroup) {
        if (V2) return new Path[]{cpuGroup};
        Path relative = ROOT.resolve("cpu").relativize(cpuGroup);
        return new Path[]{cpuGroup, ROOT.resolve("memory").resolve(relative)};
    }

    private static void enable(Path group) throws IOException {
        Path control = group.resolve("cgroup.subtree_control");
        java.util.Set<String> on = java.util.Set.of(Files.readString(control).trim().split("\\s+"));
        if (!on.contains("cpu")) Files.writeString(control, "+cpu");
        if (!on.contains("memory")) Files.writeString(control, "+memory");
    }

    private static void write(Path cpuGroup, Limits limits) throws IOException {
        long quota = limits.cpuPercent() <= 0 ? -1 : PERIOD_US * limits.cpuPercent() / 100;
        long bytes = limits.memoryMb() <= 0 ? -1 : limits.memoryMb() * 1024L * 1024L;
        if (V2) {
            Files.writeString(cpuGroup.resolve("cpu.max"), (quota < 0 ? "max" : quota) + " " + PERIOD_US);
            Files.writeString(cpuGroup.resolve("memory.max"), bytes < 0 ? "max" : Long.toString(bytes));
        } else {
            Path[] h = hierarchies(cpuGroup);
            Files.writeString(h[0].resolve("cpu.cfs_period_us"), Long.toString(PERIOD_US));
            Files.writeString(h[0].resolve("cpu.cfs_quota_us"), Long.toString(quota));
            Files.writeString(h[1].resolve("memory.limit_in_bytes"), Long.toString(bytes));
        }
    }
}
