package de.pocketcloud.cloud.server;

import de.pocketcloud.api.component.server.ICloudServer;
import de.pocketcloud.api.component.template.ITemplate;
import de.pocketcloud.api.search.ServerSearchQuery;
import de.pocketcloud.cloud.PocketCloud;
import de.pocketcloud.cloud.console.log.CloudLogger;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.function.Supplier;
import de.pocketcloud.api.component.player.ICloudPlayer;

/**
 * Restarts the servers of a template one after another, so the template never runs with fewer servers:
 * a new server is started (and gets the current template version) before an old one stops. The players of the
 * stopped server are sent to a lobby by the proxy's fallback handler. Works from any node: starts and stops go
 * through the cluster like the console commands.
 */
public final class RollingRestart {

    private static final long STEP_TIMEOUT_MS = 180_000;
    private static final long REPLACEMENT_WAIT_MS = 10_000;
    private static final long REACHABLE_WAIT_MS = 60_000;

    /** Seconds before the end of a countdown at which the players are told again. */
    private static final int[] ANNOUNCE_AT = {1800, 900, 600, 300, 120, 60, 30, 15, 10, 5, 4, 3, 2, 1};
    public static final String DEFAULT_MESSAGE = "§eThis server restarts in §c{time}§e.";

    private static final Set<String> running = ConcurrentHashMap.newKeySet();
    /** template → seconds left of its countdown (0 once the servers are being restarted) */
    private static final Map<String, Integer> countdowns = new ConcurrentHashMap<>();
    private static final Set<String> cancelled = ConcurrentHashMap.newKeySet();
    /** Templates that were updated again during their restart: restarted once more afterwards. */
    private static final Set<String> again = ConcurrentHashMap.newKeySet();

    private RollingRestart() {
    }

    /** @return false if a rolling restart of this template is already running */
    public static boolean start(ITemplate template, Consumer<String> log) {
        return start(template, 0, null, log);
    }

    /**
     * Like {@link #start(ITemplate, Consumer)}, after a countdown of {@code seconds} during which the players on the
     * template's servers are told {@code message} ({@code {time}} = time left) now and again at fixed points.
     */
    public static boolean start(ITemplate template, int seconds, String message, Consumer<String> log) {
        if (!running.add(template.name())) return false;
        cancelled.remove(template.name());
        Thread.ofVirtual().name("rolling-restart-" + template.name()).start(() -> {
            try {
                if (seconds > 0 && !countdown(template, seconds, message == null || message.isBlank() ? DEFAULT_MESSAGE : message, log)) return;
                countdowns.put(template.name(), 0);
                run(template, log);
            } catch (Exception e) {
                log.accept("§cRolling restart of §b" + template.name() + " §cstopped§8: §c" + e.getMessage());
            } finally {
                countdowns.remove(template.name());
                running.remove(template.name());
                if (again.remove(template.name())) start(template, log);
            }
        });
        return true;
    }

    /** Stops a countdown; a restart that already began goes on. @return false if no countdown is running */
    public static boolean cancel(String template) {
        Integer left = countdowns.get(template);
        if (left == null || left == 0) return false;
        cancelled.add(template);
        return true;
    }

    /** Seconds left of the countdown of a template, 0 while its servers are restarted, empty if nothing runs. */
    public static Optional<Integer> state(String template) {
        return Optional.ofNullable(countdowns.get(template));
    }

    private static boolean countdown(ITemplate template, int seconds, String message, Consumer<String> log) throws InterruptedException {
        log.accept("Restarting the servers of §b" + template.name() + " §rin §b" + time(seconds) + "§r.");
        for (int left = seconds; left > 0; left--) {
            countdowns.put(template.name(), left);
            if (cancelled.remove(template.name())) {
                log.accept("Restart of §b" + template.name() + " §rcancelled.");
                return false;
            }
            if (left == seconds || announceAt(left)) {
                String text = message.replace("{time}", time(left));
                for (var player : PocketCloud.instance().players().getAll()) {
                    if (!onTemplate(player, template.name())) continue;
                    player.sendMessage(text);
                    if (left <= 5) player.sendTitle("§c" + left, text);
                }
            }
            Thread.sleep(1000);
        }
        return !cancelled.remove(template.name());
    }

    private static boolean announceAt(int left) {
        for (int a : ANNOUNCE_AT) if (a == left) return true;
        return false;
    }

    private static boolean onTemplate(ICloudPlayer player, String template) {
        return player.currentServer().map(s -> template.equals(s.templateName())).orElse(false)
                || player.currentProxy().map(s -> template.equals(s.templateName())).orElse(false);
    }

    static String time(int seconds) {
        if (seconds >= 60 && seconds % 60 == 0) return seconds / 60 + " min";
        if (seconds >= 60) return seconds / 60 + ":" + String.format("%02d", seconds % 60) + " min";
        return seconds + " s";
    }

    /** After a template update (cluster.restartOnUpdate): restart now, or once more after the running restart. */
    public static void onTemplateUpdated(String templateName) {
        if (!PocketCloud.instance().config().cluster().restartOnUpdate().contains(templateName)) return;
        Optional<ITemplate> template = PocketCloud.instance().templates().get(templateName);
        if (template.isEmpty()) return;
        if (!start(template.get(), CloudLogger.get()::info)) again.add(templateName);
    }

    private static void run(ITemplate template, Consumer<String> log) throws InterruptedException {
        CloudServerManager servers = PocketCloud.instance().servers();
        // by uuid: a replacement can get the name (id) of a server that was stopped before
        List<ICloudServer> old = servers(template).stream().sorted(Comparator.comparing(ICloudServer::name)).toList();
        if (old.isEmpty()) {
            log.accept("Template §b" + template.name() + " §rhas no running servers.");
            return;
        }
        log.accept("Restarting §b" + old.size() + " §rserver(s) of §b" + template.name() + " §rone after another...");
        Set<UUID> known = new HashSet<>(old.stream().map(ICloudServer::uuid).toList()); // everything else is a replacement
        for (ICloudServer oldServer : old) {
            String name = oldServer.name();
            UUID uuid = oldServer.uuid();
            Optional<ICloudServer> server = find(template, uuid);
            if (server.isEmpty()) continue;
            int onlineBefore = online(template);

            if (!template.settings().staticServers() && servers(template).size() < template.settings().maxServerCount()) {
                servers.start(template, 1);
                UUID fresh = waitFor(() -> servers(template).stream()
                        .filter(s -> !known.contains(s.uuid()) && s.status().isOnline(true))
                        .map(ICloudServer::uuid).findFirst(), "a new server of " + template.name() + " to start");
                known.add(fresh);
                waitReachable(template, fresh);
                servers.stop(server.get(), false);
                waitFor(() -> find(template, uuid).isEmpty() ? Optional.of(name) : Optional.empty(), name + " to stop");
            } else {
                // static servers or maxServerCount reached: stop first, then wait for the replacement
                int countBefore = servers(template).size();
                servers.stop(server.get(), false);
                waitFor(() -> find(template, uuid).isEmpty() ? Optional.of(name) : Optional.empty(), name + " to stop");
                long deadline = System.currentTimeMillis() + REPLACEMENT_WAIT_MS;
                while (servers(template).size() < countBefore && System.currentTimeMillis() < deadline) Thread.sleep(500);
                if (servers(template).size() < countBefore) servers.start(template, 1); // the auto start did not replace it
                waitFor(() -> online(template) >= onlineBefore ? Optional.of(name) : Optional.empty(), "the replacement of " + name + " to start");
                servers(template).forEach(s -> known.add(s.uuid()));
            }
            log.accept("Restarted §b" + name + "§r.");
        }
        log.accept("All servers of §b" + template.name() + " §rwere §arestarted§r.");
    }

    /**
     * NetherNet servers report ONLINE a moment before their signaling (TCP on the server port) accepts connections;
     * players moved there earlier get "connection refused". Waits for the port, at most {@link #REACHABLE_WAIT_MS}.
     */
    private static void waitReachable(ITemplate template, UUID uuid) throws InterruptedException {
        String transport = template.serverSoftware().config().transport();
        if (!"nethernet".equalsIgnoreCase(transport)) return;
        Optional<ICloudServer> server = find(template, uuid);
        if (server.isEmpty()) return;
        InetSocketAddress address = new InetSocketAddress(server.get().data().address(), server.get().data().port());
        long deadline = System.currentTimeMillis() + REACHABLE_WAIT_MS;
        while (System.currentTimeMillis() < deadline) {
            try (Socket socket = new Socket()) {
                socket.connect(address, 1000);
                return;
            } catch (IOException e) {
                Thread.sleep(500);
            }
        }
        CloudLogger.get().debug("{} is ONLINE but {} does not accept connections yet, continuing", server.get().name(), address);
    }

    private static Collection<ICloudServer> servers(ITemplate template) {
        return PocketCloud.instance().servers().query(ServerSearchQuery.create().ofTemplate(template));
    }

    private static Optional<ICloudServer> find(ITemplate template, UUID uuid) {
        return servers(template).stream().filter(s -> s.uuid().equals(uuid)).findFirst();
    }

    private static int online(ITemplate template) {
        return (int) servers(template).stream().filter(s -> s.status().isOnline(true)).count();
    }

    private static <T> T waitFor(Supplier<Optional<T>> check, String what) throws InterruptedException {
        long deadline = System.currentTimeMillis() + STEP_TIMEOUT_MS;
        while (System.currentTimeMillis() < deadline) {
            Optional<T> result = check.get();
            if (result.isPresent()) return result.get();
            Thread.sleep(500);
        }
        throw new IllegalStateException("timed out waiting for " + what);
    }
}
