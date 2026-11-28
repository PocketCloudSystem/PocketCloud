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
    /** enough for a week of statistics of a regular player; the panel shows the last 30 */
    private static final int MAX_SESSIONS = 300;
    private static final Gson GSON = new Gson();
    private static final Path FILE = PocketCloudPaths.storage().internal().with("players").with("history.json").asPath();

    /** One stay on a server; {@code end} is 0 while the player is still there. */
    public static final class Session {
        public String server;
        public String proxy;
        /** null in files written before templates were recorded */
        public String template;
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
    record Seen(String name, String xuid, String server, String proxy, String template) {
        static Seen of(ICloudPlayer p) {
            String template = p.currentServer().or(p::currentProxy).map(s -> s.templateName()).orElse(null);
            return new Seen(p.name(), p.xboxUserId(), p.currentServerName() != null ? p.currentServerName() : p.currentProxyName(), p.currentProxyName(), template);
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
                    open(record, server, player.proxy(), player.template(), now);
                }
            } else {
                open(record, server, player.proxy(), player.template(), now);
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

    private static void open(Record record, String server, String proxy, String template, long now) {
        Session session = new Session();
        session.server = server;
        session.proxy = proxy;
        session.template = template;
        session.start = now;
        record.sessions.add(session);
        while (record.sessions.size() > MAX_SESSIONS) record.sessions.removeFirst();
    }

    /**
     * Per template (proxies left out) between {@code from} and {@code now}: unique players, sessions, playtime, the most
     * players at the same time and when, and the playtime per hour of the day (UTC, index 0 = 00:00-01:00).
     */
    public record TemplateStats(String template, int players, int sessions, long playtimeMs, int peak, long peakAt, long[] hourlyMs) {
    }

    public static synchronized List<TemplateStats> stats(long from, long now) {
        record Interval(String player, long start, long end) {
        }
        Map<String, List<Interval>> byTemplate = new TreeMap<>();
        for (Record r : RECORDS.values()) {
            for (Session s : r.sessions) {
                long end = s.end == 0 ? now : s.end;
                if (end <= from || s.server == null || s.server.equals(s.proxy)) continue;
                String template = s.template != null ? s.template : s.server.replaceFirst("-\\d+$", "");
                byTemplate.computeIfAbsent(template, _ -> new ArrayList<>()).add(new Interval(r.name, Math.max(s.start, from), end));
            }
        }
        List<TemplateStats> result = new ArrayList<>();
        byTemplate.forEach((template, intervals) -> {
            long playtime = 0;
            long[] hourly = new long[24];
            List<long[]> events = new ArrayList<>(); // time, +1/-1
            for (Interval i : intervals) {
                playtime += i.end - i.start;
                for (long t = i.start; t < i.end; ) {
                    long next = Math.min(i.end, (t / 3_600_000 + 1) * 3_600_000);
                    hourly[(int) ((t / 3_600_000) % 24)] += next - t;
                    t = next;
                }
                events.add(new long[]{i.start, 1});
                events.add(new long[]{i.end, -1});
            }
            // at the same time, a leave counts before a join (a server switch is not two players)
            events.sort(Comparator.<long[]>comparingLong(e -> e[0]).thenComparingLong(e -> e[1]));
            int current = 0, peak = 0;
            long peakAt = 0;
            for (long[] e : events) {
                current += (int) e[1];
                if (current > peak) {
                    peak = current;
                    peakAt = e[0];
                }
            }
            int players = (int) intervals.stream().map(Interval::player).distinct().count();
            result.add(new TemplateStats(template, players, intervals.size(), playtime, peak, peakAt, hourly));
        });
        result.sort(Comparator.comparingLong(TemplateStats::playtimeMs).reversed());
        return result;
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
                if (r == null || r.name == null) continue; // a broken entry must not drop the whole history
                if (r.sessions == null) r.sessions = new ArrayList<>();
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
