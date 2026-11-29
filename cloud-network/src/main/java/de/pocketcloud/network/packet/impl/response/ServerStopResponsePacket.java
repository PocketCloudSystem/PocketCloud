package de.pocketcloud.network.packet.impl.response;

import de.pocketcloud.api.CloudAPI;
import de.pocketcloud.api.component.server.ICloudServer;
import de.pocketcloud.api.network.packet.ClientboundPacket;
import de.pocketcloud.api.network.packet.data.IPacketData;
import de.pocketcloud.network.packet.ResponsePacket;
import de.pocketcloud.shared.network.packet.type.ActionFailureReason;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.util.Collection;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

@NoArgsConstructor
@Getter
public final class ServerStopResponsePacket extends ResponsePacket implements ClientboundPacket {

    private ActionFailureReason errorReason;
    private Collection<? extends ICloudServer> affectedServers;

    public ServerStopResponsePacket(ActionFailureReason errorReason, Collection<? extends ICloudServer> affectedServers) {
        this.errorReason = errorReason;
        this.affectedServers = affectedServers;
    }

    @Override
    public void encodePayload(IPacketData packetData) {
        packetData.writeAll(errorReason, affectedServers);
    }

    @Override
    public void decodePayload(IPacketData packetData) {
        errorReason = packetData.readEnum(ActionFailureReason.class);
        // BaseCloudServer cannot be built from a map (its storage type is abstract), so look the servers up by uuid
        affectedServers = packetData.readArray().stream()
                .filter(o -> o instanceof Map<?, ?> m && m.get("uuid") != null)
                .map(o -> CloudAPI.instance().servers().get(UUID.fromString(String.valueOf(((Map<?, ?>) o).get("uuid")))).orElse(null))
                .filter(Objects::nonNull)
                .toList();
    }

    public static ServerStopResponsePacket create(ActionFailureReason errorReason, Collection<? extends ICloudServer> affectedServers) {
        return new ServerStopResponsePacket(errorReason, affectedServers);
    }
}