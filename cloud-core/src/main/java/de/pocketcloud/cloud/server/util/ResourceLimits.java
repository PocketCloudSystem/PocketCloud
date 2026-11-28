package de.pocketcloud.cloud.server.util;

import de.pocketcloud.cloud.PocketCloud;
import de.pocketcloud.cloud.console.log.CloudLogger;
import de.pocketcloud.cloud.server.CloudServer;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

/**
 * CPU and memory limits for the servers of this node and for all of them together (node limit, {@code node.yml}).
 * Limits can be changed while the servers run. The first method that works here is used ({@link Method}):
 * <ol>
 *     <li>cgroups (v2, or v1 with the cpu and memory controllers), needs root: every server gets the group
 *     {@code pocketcloud-<node>/<server>}, the group {@code pocketcloud-<node>} caps all servers together;</li>
 *     <li>systemd of the user (no root, cgroup v2 with delegation): every server gets the scope
 *     {@code pocketcloud_<node>_<server>.scope} in the slice {@code pocketcloud_<node>.slice};</li>
 *     <li>CPU affinity with {@code taskset} (no root, no cgroups): CPU only, rounded up to whole cores; servers are
 *     pinned to cores, the node limit is the set of cores all servers share. Memory is not limited.</li>
 * </ol>
 * The environment variable {@code POCKETCLOUD_LIMITS} (cgroup, systemd, affinity, none) forces one.
 * <p>
 * CPU is in percent of one core (200 = two cores), memory in MB; 0 means no limit. The memory limit is hard: a server
 * above it is killed by the kernel, so keep it above the server's maxMemory (JVM heap plus overhead).
 */
public final class ResourceLimits {

    public record Limits(int cpuPercent, int memoryMb) {
        public static final Limits NONE = new Limits(0, 0);
    }

    public enum Method {
        CGROUP("cgroups", true), SYSTEMD("systemd (user)", true), AFFINITY("CPU cores (taskset)", false), NONE("none", false);

        public final String label;
        public final boolean memory;

        Method(String label, boolean memory) {
            this.label = label;
            this.memory = memory;
        }
    }

    private static final Path ROOT = Path.of("/sys/fs/cgroup");
    private static final long PERIOD_US = 100_000;
    private static final boolean V2 = Files.exists(ROOT.resolve("cgroup.controllers"));
    /** server → limits set at runtime; gone when the server stops */
    private static final Map<String, Limits> serverLimits = new ConcurrentHashMap<>();
    /** server → pid, for methods that act on the process */
    private static final Map<String, Long> pids = new ConcurrentHashMap<>();
    private static volatile Method method;
    private static volatile String unsupported;
    private static volatile boolean nodeApplied;

    private ResourceLimits() {
    }

    /** The method used on this node (detected once). */
    public static Method method() {
        if (method != null) return method;
        synchronized (ResourceLimits.class) {
            if (method != null) return method;
            String forced = System.getenv("POCKETCLOUD_LIMITS");
            List<String> problems = new ArrayList<>();
            for (Method m : Method.values()) {
                if (m == Method.NONE) break;
                if (forced != null && !forced.equalsIgnoreCase(m.name())) continue;
                try {
                    probe(m);
                    return method = m;
                } catch (IOException | RuntimeException e) {
                    problems.add(m.label + ": " + e.getMessage());
                }
            }
            unsupported = problems.isEmpty() ? "turned off with POCKETCLOUD_LIMITS" : String.join("; ", problems);
            return method = Method.NONE;
        }
    }

    /** null if limits work here, otherwise the reason */
    public static String supported() {
        return method() == Method.NONE ? unsupported : null;
    }

    /** null if these limits can be applied here, otherwise the reason */
    public static String refused(Limits limits) {
        String reason = supported();
        if (reason != null) return reason;
        if (limits.memoryMb() > 0 && !method().memory)
            return "memory limits need cgroups or systemd, " + method().label + " only limits CPU (set maxMemory in the template instead)";
        return null;
    }

    public static Limits server(String name) {
        return serverLimits.getOrDefault(name, Limits.NONE);
    }

    /** Applies the node limits from node.yml (at start and after a change). */
    public static void applyNode() {
        if (supported() != null) return;
        var cfg = PocketCloud.instance().nodeConfig();
        Limits limits = new Limits(cfg.serversCpuLimit(), cfg.serversMemoryLimitMb());
        try {
            switch (method()) {
                case CGROUP -> write(node(""), limits);
                case SYSTEMD -> setProperties(slice(), limits);
                // the node's cores changed, so every server's share changes too
                case AFFINITY -> {
                    for (String server : pids.keySet()) apply(server, server(server));
                }
                case NONE -> {
                }
            }
        } catch (IOException e) {
            nodeApplied = false; // systemd: the slice exists only once a server runs in it; tried again then
            CloudLogger.get().warn("Could not apply the node limits§8: §c{}", e.getMessage());
        }
    }

    /** Puts a started server under the limits. */
    public static void attach(CloudServer server, long pid) {
        if (supported() != null) return;
        String name = server.name();
        pids.put(name, pid);
        try {
            switch (method()) {
                case CGROUP -> {
                    Path group = node(name);
                    write(group, server(name));
                    for (Path g : hierarchies(group)) Files.writeString(g.resolve("cgroup.procs"), Long.toString(pid));
                }
                case SYSTEMD -> {
                    run("busctl", "--user", "call", "org.freedesktop.systemd1", "/org/freedesktop/systemd1",
                            "org.freedesktop.systemd1.Manager", "StartTransientUnit", "ssa(sv)a(sa(sv))",
                            unit(name), "replace", "2", "PIDs", "au", "1", Long.toString(pid), "Slice", "s", slice(), "0");
                    apply(name, server(name));
                }
                case AFFINITY -> apply(name, server(name));
                case NONE -> {
                }
            }
        } catch (IOException e) {
            CloudLogger.get().warn("Could not put §b{} §runder its limits§8: §c{}", name, e.getMessage());
        }
        if (!nodeApplied) {
            nodeApplied = true;
            applyNode();
        }
    }

    /** Changes the limits of a running server of this node. */
    public static void setServer(CloudServer server, Limits limits) throws IOException {
        String reason = refused(limits);
        if (reason != null) throw new IOException(reason);
        if (limits.equals(Limits.NONE)) serverLimits.remove(server.name());
        else serverLimits.put(server.name(), limits);
        apply(server.name(), limits);
    }

    public static void detach(String server) {
        serverLimits.remove(server);
        pids.remove(server);
        // a systemd scope ends with its process, affinity ends with the process
        if (method() != Method.CGROUP) return;
        for (Path g : hierarchies(base().resolve(server))) {
            try {
                Files.deleteIfExists(g);
            } catch (IOException ignored) {
                // still has a process (it is exiting); the group is reused when a server gets the same name
            }
        }
    }

    private static void apply(String server, Limits limits) throws IOException {
        switch (method()) {
            case CGROUP -> write(node(server), limits);
            case SYSTEMD -> setProperties(unit(server), limits);
            case AFFINITY -> {
                Long pid = pids.get(server);
                if (pid != null) run("taskset", "-a", "-p", "-c", cores(server, limits.cpuPercent()), Long.toString(pid));
            }
            case NONE -> {
            }
        }
    }

    private static void probe(Method m) throws IOException {
        if (!System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("linux")) throw new IOException("only on Linux");
        switch (m) {
            case CGROUP -> node(""); // creates the groups
            case SYSTEMD -> run("systemctl", "--user", "show-environment");
            case AFFINITY -> run("taskset", "-p", Long.toString(ProcessHandle.current().pid()));
            case NONE -> {
            }
        }
    }

    // ------------------------------------------------------------------ systemd

    private static String slice() {
        return "pocketcloud_" + unitPart(PocketCloud.instance().nodeConfig().name()) + ".slice";
    }

    private static String unit(String server) {
        return "pocketcloud_" + unitPart(PocketCloud.instance().nodeConfig().name()) + "_" + unitPart(server) + ".scope";
    }

    /** "-" in a slice name means nesting, so only letters, digits and "_" */
    private static String unitPart(String s) {
        return s.replaceAll("[^A-Za-z0-9_]", "_");
    }

    private static void setProperties(String unit, Limits limits) throws IOException {
        run("systemctl", "--user", "set-property", "--runtime", unit,
                "CPUQuota=" + (limits.cpuPercent() > 0 ? limits.cpuPercent() + "%" : ""),
                "MemoryMax=" + (limits.memoryMb() > 0 ? limits.memoryMb() + "M" : "infinity"));
    }

    // ------------------------------------------------------------------ affinity

    /**
     * Cores for a server: the node gets the last {@code ceil(nodeCpu/100)} cores (all without a node limit), a server
     * {@code ceil(cpu/100)} of them, starting at a core picked by its name so servers spread out.
     */
    static String cores(String server, int cpuPercent) {
        int total = Runtime.getRuntime().availableProcessors();
        int nodeCpu = PocketCloud.instance().nodeConfig().serversCpuLimit();
        return cores(server, cpuPercent, nodeCpu, total);
    }

    static String cores(String server, int cpuPercent, int nodeCpu, int total) {
        int nodeCores = nodeCpu > 0 ? Math.clamp((nodeCpu + 99) / 100, 1, total) : total;
        int count = cpuPercent > 0 ? Math.clamp((cpuPercent + 99) / 100, 1, nodeCores) : nodeCores;
        int first = total - nodeCores;
        int start = Math.floorMod(server.hashCode(), nodeCores);
        StringJoiner list = new StringJoiner(",");
        for (int i = 0; i < count; i++) list.add(Integer.toString(first + (start + i) % nodeCores));
        return list.toString();
    }

    // ------------------------------------------------------------------ commands

    private static void run(String... command) throws IOException {
        Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
        try {
            if (!process.waitFor(5, TimeUnit.SECONDS)) {
                process.destroyForcibly();
                throw new IOException(command[0] + " did not answer");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("interrupted");
        }
        if (process.exitValue() != 0) {
            String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8).trim();
            throw new IOException(command[0] + " failed: " + (output.isEmpty() ? "exit " + process.exitValue() : output.lines().findFirst().orElse("")));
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
        Set<String> on = Set.of(Files.readString(control).trim().split("\\s+"));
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
