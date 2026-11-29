package de.pocketcloud.bridge.task;

import de.pocketcloud.bridge.CloudBridge;
import de.pocketcloud.network.packet.RequestPacket;

public final class RequestTimeoutTask implements Runnable {

    private final int timeout = CloudBridge.instance().environmentConfig().localServerTimeout() * 1000;

    @Override
    public void run() {
        for (RequestPacket packet : CloudBridge.instance().requests().getAll().values()) {
            // a request that asked for its own timeout (e.g. the 5 s reconnect handshake) gets it; others keep the long default
            int limit = packet.getTimeoutMs() != RequestPacket.DEFAULT_TIMEOUT_MS ? packet.getTimeoutMs() : timeout;
            if ((packet.getSentTimestamp() + limit) <= System.currentTimeMillis()) {
                CloudBridge.instance().requests().reject(packet);
            }
        }
    }
}