package de.pocketcloud.cloud.util;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class PlayerHistoryTest {

    @Test
    void opensSwitchesAndClosesSessions() {
        PlayerHistory.clear();
        PlayerHistory.tick(List.of(new PlayerHistory.Seen("Steve", "x1", "Lobby-1", "Proxy-1", "Lobby")), 1_000);
        PlayerHistory.tick(List.of(new PlayerHistory.Seen("Steve", "x1", "Game-1", "Proxy-1", "Game")), 11_000);
        assertTrue(PlayerHistory.get("steve").orElseThrow().online());
        PlayerHistory.tick(List.of(), 21_000);

        PlayerHistory.Record r = PlayerHistory.get("STEVE").orElseThrow();
        assertFalse(r.online());
        assertEquals(2, r.sessions.size());
        assertEquals("Lobby-1", r.sessions.get(0).server);
        assertEquals(11_000, r.sessions.get(0).end);
        assertEquals(21_000, r.sessions.get(1).end);
        assertEquals(10_000, r.playtimeMs);
        assertEquals(List.of(r), PlayerHistory.search("tev", 10));
    }

    @Test
    void statsPerTemplate() {
        PlayerHistory.clear();
        long h = 3_600_000;
        // two players on Lobby at the same time (peak 2), one switches to Game, proxies do not count
        PlayerHistory.tick(List.of(new PlayerHistory.Seen("A", null, "Lobby-1", "Proxy-1", "Lobby"),
                new PlayerHistory.Seen("B", null, "Lobby-2", "Proxy-1", "Lobby"),
                new PlayerHistory.Seen("C", null, "Proxy-1", "Proxy-1", "Proxy")), h);
        PlayerHistory.tick(List.of(new PlayerHistory.Seen("A", null, "Game-1", "Proxy-1", "Game")), 2 * h);
        PlayerHistory.tick(List.of(), 2 * h + h / 2);

        var stats = PlayerHistory.stats(0, 3 * h);
        assertEquals(List.of("Lobby", "Game"), stats.stream().map(PlayerHistory.TemplateStats::template).toList());
        var lobby = stats.get(0);
        assertEquals(2, lobby.players());
        assertEquals(2, lobby.peak());
        assertEquals(2 * h, lobby.playtimeMs());
        assertEquals(2 * h, lobby.hourlyMs()[1]);
        assertEquals(h / 2, stats.get(1).hourlyMs()[2]);
        // only the time inside the range counts
        assertEquals(h, PlayerHistory.stats(h + h / 2, 3 * h).get(0).playtimeMs());
    }
}
