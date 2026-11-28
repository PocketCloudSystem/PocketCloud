package de.pocketcloud.cloud.server.util;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ResourceLimitsTest {

    @Test
    void coresStayInsideTheNodeShare() {
        // 8 cores, node limited to 300 % = the last 3 cores (5, 6, 7)
        for (String server : new String[]{"Lobby-1", "Lobby-2", "BedWars-7"}) {
            for (String core : ResourceLimits.cores(server, 150, 300, 8).split(",")) {
                int c = Integer.parseInt(core);
                assertEquals(true, c >= 5 && c <= 7, server + " got core " + c);
            }
            assertEquals(2, ResourceLimits.cores(server, 150, 300, 8).split(",").length);
        }
        assertEquals("0,1,2,3", sorted(ResourceLimits.cores("x", 0, 0, 4)));
        assertEquals(3, ResourceLimits.cores("x", 900, 300, 8).split(",").length);
        assertEquals(1, ResourceLimits.cores("x", 10, 0, 4).split(",").length);
    }

    private static String sorted(String list) {
        return String.join(",", java.util.Arrays.stream(list.split(",")).sorted().toList());
    }
}
