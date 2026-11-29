package de.pocketcloud.cloud.network.packet.handler;

import de.pocketcloud.api.CloudAPI;
import de.pocketcloud.api.network.handler.PacketHandler;
import de.pocketcloud.api.network.handler.PacketListener;
import de.pocketcloud.api.network.packet.data.IPacketData;
import de.pocketcloud.api.server.ServerStatus;
import de.pocketcloud.cloud.PocketCloud;
import de.pocketcloud.cloud.cluster.bridge.BridgeClusterModule;
import de.pocketcloud.cloud.cluster.bridge.packet.NodeServerActionPacket;
import de.pocketcloud.cloud.network.client.ServerClient;
import de.pocketcloud.cloud.provider.CloudProvider;
import de.pocketcloud.cloud.server.CloudServer;
import de.pocketcloud.network.packet.impl.SyncPacket;
import de.pocketcloud.shared.sync.SyncType;

import java.util.UUID;

public final class SyncPacketHandler implements PacketListener {

    @PacketHandler(SyncPacket.class)
    public void handle(SyncPacket packet, ServerClient sender) {
        SyncType syncType = packet.getSyncType();
        IPacketData data = packet.getRemainingData();

        if (syncType == SyncType.SERVER_STATUS) {
            handleServerStatus(data, sender);
        } else if (syncType == SyncType.SERVER_STORAGE) {
            handleServerStorage(data, sender);
        } else if (syncType == SyncType.PLAYER_NOTIFICATION_STATE) {
            handlePlayerUpdateNotificationState(data, sender);
        } else if (syncType == SyncType.PLAYER_WHITELIST_STATE) {
            handlePlayerUpdateWhitelistState(data, sender);
        }
    }

    public void handleServerStatus(IPacketData data, ServerClient sender) {
        PocketCloud.instance().servers().get(data.readString()).ifPresent(server -> {
            String status = data.readString();
            if (server instanceof CloudServer cs && cs.remote()) {
                // The owning node publishes status changes of its servers.
                BridgeClusterModule.get().ifPresent(m -> m.requestAction(cs, NodeServerActionPacket.Action.STATUS, status, null));
                return;
            }
            server.status(ServerStatus.valueOf(status));
        });
    }

    public void handleServerStorage(IPacketData data, ServerClient sender) {
        CloudAPI.instance().servers().get(UUID.fromString(data.readString()))
                .ifPresent(s -> {
                    var storage = data.readMap();
                    s.storage().syncIn(storage);
                    s.storage().syncOut(); // to the other servers of this node, they kept the old storage
                    // shortcut: in a cluster only this node and the owner node pass it on to their servers; send it to every node when 3+ nodes need it
                    if (s instanceof CloudServer cs && cs.remote()) {
                        BridgeClusterModule.get().ifPresent(m -> m.requestAction(cs, NodeServerActionPacket.Action.STORAGE, null, storage));
                    }
                });
    }

    public void handlePlayerUpdateNotificationState(IPacketData data, ServerClient sender) {
        String playerName = data.readString();
        boolean value = data.readBool();

        if (value) CloudProvider.current().enablePlayerNotifications(playerName);
        else CloudProvider.current().disablePlayerNotifications(playerName);
    }

    public void handlePlayerUpdateWhitelistState(IPacketData data, ServerClient sender) {
        String playerName = data.readString();
        boolean value = data.readBool();

        if (value) CloudProvider.current().addToWhitelist(playerName);
        else CloudProvider.current().removeFromWhitelist(playerName);
    }
}