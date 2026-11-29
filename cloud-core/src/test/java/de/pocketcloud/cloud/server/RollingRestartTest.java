package de.pocketcloud.cloud.server;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class RollingRestartTest {

    @Test
    void countdownTime() {
        assertEquals("5 min", RollingRestart.time(300));
        assertEquals("1:30 min", RollingRestart.time(90));
        assertEquals("1:05 min", RollingRestart.time(65));
        assertEquals("45 s", RollingRestart.time(45));
    }
}
