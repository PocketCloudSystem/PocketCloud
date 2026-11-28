package de.pocketcloud.cloud.util;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;
import de.pocketcloud.api.component.player.ICloudPlayer;
import de.pocketcloud.cloud.PocketCloud;
import de.pocketcloud.cloud.console.log.CloudLogger;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Who played when and where (web panel player history). Every node looks at the player list every 10 s; in a cluster
 * every node knows all players, so each node keeps the full history and answers from its own copy. Stored in
 * {@code storage/internal/players/history.json}.
 * shortcut: one JSON file, rewritten once a minute; move it into the database provider if it grows to many thousands
 * of players.
 */
public final class PlayerHistory {

    public static final long INTERVAL_MS = 10_000;
    private static final long SAVE_MS = 60_000;
    private static final int MAX_SESSIONS = 30;
    private static final Gson GSON = new Gson();
    private static final Path FILE = PocketCloudPaths.storage().internal().with("players").with("history.json").asPath();

    /** One stay on a server; {@code end} is 0 while the player is still there. */
    public static final class Session {
        public String server;
        public String proxy;
        public long start;
        public long end;
    }

    public static final class Record {
        public String name;
        public String xuid;
        public long firstSeen;
        public long lastSeen;
        public long playtimeMs;
        public List<Session> sessions = new ArrayList<>();

        public boolean online() {
            return !sessions.isEmpty() && sessions.getLast().end == 0;
        }
    }

    /** What a tick needs of an online player. */
    record Seen(String name, String xuid, String server, String proxy) {
        static Seen of(ICloudPlayer p) {
            return new Seen(p.name(), p.xboxUserId(), p.currentServerName() != null ? p.currentServerName() : p.currentProxyName(), p.currentProxyName());
        }
    }

    private static final Map<String, Record> RECORDS = new HashMap<>();
    private static final AtomicBoolean STARTED = new AtomicBoolean();
    private static boolean dirty;
    private static long lastTick;

    private PlayerHistory() {
    }

    public static void start() {
        if (!STARTED.compareAndSet(false, true)) return;
        load();
        Thread.ofVirtual().name("PocketCloud-PlayerHistory").start(() -> {
            long lastSave = System.currentTimeMillis();
            while (true) {
                try {
                    Thread.sleep(INTERVAL_MS);
                    tick(PocketCloud.instance().players().getAll().stream().map(Seen::of).toList(), System.currentTimeMillis());
                    if (System.currentTimeMillis() - lastSave >= SAVE_MS) {
                        save();
                        lastSave = System.currentTimeMillis();
                    }
                } catch (InterruptedException e) {
                    save();
                    return;
                } catch (RuntimeException e) {
                    CloudLogger.get().debug("Player history tick failed: {}", e.getMessage());
                }
            }
        });
    }

    /** Compares the online players with the open sessions: opens, switches and closes sessions. */
    static synchronized void tick(Collection<Seen> online, long now) {
        long elapsed = lastTick == 0 ? 0 : Math.min(now - lastTick, 3 * INTERVAL_MS);
        lastTick = now;
        Set<String> seen = new HashSet<>();
        for (Seen player : online) {
            String key = player.name().toLowerCase(Locale.ROOT);
            seen.add(key);
            Record record = RECORDS.computeIfAbsent(key, _ -> {
                Record r = new Record();
                r.firstSeen = now;
                return r;
            });
            record.name = player.name();
            if (player.xuid() != null) record.xuid = player.xuid();
            String server = player.server();
            Session last = record.sessions.isEmpty() ? null : record.sessions.getLast();
            if (last != null && last.end == 0) {
                record.playtimeMs += elapsed;
                if (!Objects.equals(last.server, server)) {
                    last.end = now;
                    open(record, server, player.proxy(), now);
                }
            } else {
                open(record, server, player.proxy(), now);
            }
            record.lastSeen = now;
            dirty = true;
        }
        for (Map.Entry<String, Record> e : RECORDS.entrySet()) {
            Record record = e.getValue();
            if (!seen.contains(e.getKey()) && record.online()) {
                record.sessions.getLast().end = now;
                dirty = true;
            }
        }
    }

    private static void open(Record record, String server, String proxy, long now) {
        Session session = new Session();
        session.server = server;
        session.proxy = proxy;
        session.start = now;
        record.sessions.add(session);
        while (record.sessions.size() > MAX_SESSIONS) record.sessions.removeFirst();
    }

    /** Players whose name contains the query (all if empty), last seen first. */
    public static synchronized List<Record> search(String query, int limit) {
        String q = query == null ? "" : query.toLowerCase(Locale.ROOT);
        return RECORDS.entrySet().stream()
                .filter(e -> e.getKey().contains(q))
                .map(Map.Entry::getValue)
                .sorted(Comparator.comparingLong((Record r) -> r.lastSeen).reversed())
                .limit(limit)
                .toList();
    }

    public static synchronized Optional<Record> get(String name) {
        return Optional.ofNullable(RECORDS.get(name.toLowerCase(Locale.ROOT)));
    }

    public static synchronized int size() {
        return RECORDS.size();
    }

    private static synchronized void load() {
        if (!Files.exists(FILE)) return;
        try {
            List<Record> list = GSON.fromJson(Files.readString(FILE), new TypeToken<List<Record>>() {}.getType());
            if (list == null) return;
            for (Record r : list) {
                // sessions still open from the last run ended when the player was last seen
                if (r.online()) r.sessions.getLast().end = Math.max(r.sessions.getLast().start, r.lastSeen);
                RECORDS.put(r.name.toLowerCase(Locale.ROOT), r);
            }
        } catch (IOException | RuntimeException e) {
            CloudLogger.get().warn("Could not read the player history§8: §c{}", e.getMessage());
        }
    }

    private static synchronized void save() {
        if (!dirty) return;
        try {
            Files.createDirectories(FILE.getParent());
            Path tmp = FILE.resolveSibling("history.json.tmp");
            Files.writeString(tmp, GSON.toJson(RECORDS.values()));
            Files.move(tmp, FILE, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            dirty = false;
        } catch (IOException e) {
            CloudLogger.get().warn("Could not save the player history§8: §c{}", e.getMessage());
        }
    }

    static synchronized void clear() {
        RECORDS.clear();
        lastTick = 0;
    }
}
