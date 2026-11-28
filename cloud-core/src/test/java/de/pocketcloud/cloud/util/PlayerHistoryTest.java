package de.pocketcloud.cloud.util;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class PlayerHistoryTest {

    @Test
    void opensSwitchesAndClosesSessions() {
        PlayerHistory.clear();
        PlayerHistory.tick(List.of(new PlayerHistory.Seen("Steve", "x1", "Lobby-1", "Proxy-1")), 1_000);
        PlayerHistory.tick(List.of(new PlayerHistory.Seen("Steve", "x1", "Game-1", "Proxy-1")), 11_000);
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
}
