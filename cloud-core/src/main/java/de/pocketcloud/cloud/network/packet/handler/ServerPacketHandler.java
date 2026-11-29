package de.pocketcloud.cloud.network.packet.handler;

import de.pocketcloud.api.CloudAPI;
import de.pocketcloud.api.network.handler.PacketHandler;
import de.pocketcloud.api.network.handler.PacketListener;
import de.pocketcloud.api.search.ServerSearchQuery;
import de.pocketcloud.api.server.ServerStatus;
import de.pocketcloud.api.server.VerificationStatus;
import de.pocketcloud.cloud.PocketCloud;
import de.pocketcloud.cloud.console.log.CloudLogger;
import de.pocketcloud.cloud.event.impl.server.ServerRequestVerificationEvent;
import de.pocketcloud.cloud.network.client.ServerClient;
import de.pocketcloud.cloud.server.CloudServer;
import de.pocketcloud.cloud.server.CloudServersHandler;
import de.pocketcloud.common.util.NumberUtils;
import de.pocketcloud.network.packet.impl.DisconnectPacket;
import de.pocketcloud.network.packet.impl.KeepAlivePacket;
import de.pocketcloud.network.packet.impl.request.ServerHandshakeRequestPacket;
import de.pocketcloud.network.packet.impl.request.ServerSaveRequestPacket;
import de.pocketcloud.network.packet.impl.request.ServerStartRequestPacket;
import de.pocketcloud.network.packet.impl.request.ServerStopRequestPacket;
import de.pocketcloud.network.packet.impl.response.ServerHandshakeResponsePacket;
import de.pocketcloud.network.packet.impl.response.ServerSaveResponsePacket;
import de.pocketcloud.network.packet.impl.response.ServerStartResponsePacket;
import de.pocketcloud.network.packet.impl.response.ServerStopResponsePacket;
import de.pocketcloud.shared.event.server.ServerVerificationDeniedEvent;
import de.pocketcloud.shared.event.server.ServerVerifiedEvent;
import de.pocketcloud.shared.network.packet.type.ActionFailureReason;
import de.pocketcloud.shared.network.packet.type.NotificationType;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;

public final class ServerPacketHandler implements PacketListener {

    @PacketHandler({ServerHandshakeRequestPacket.class})
    public void handle(ServerHandshakeRequestPacket packet, ServerClient sender) {
        var server = (CloudServer) PocketCloud.instance().servers().get(packet.getServerName()).orElse(null);
        if (server == null || server.remote()) {
            // Unknown here (e.g. a reconnecting server that is not adopted yet): answer at once, the bridge retries.
            packet.sendResponse(new ServerHandshakeResponsePacket(VerificationStatus.DENIED), sender);
            return;
        }
        String uuid = packet.getServerUuid();
        if (uuid != null && !uuid.isEmpty() && !uuid.equalsIgnoreCase(server.uuid().toString())) {
            // A stale process of an older server with the same name (e.g. an orphan that is being killed while its
            // replacement starts): it must not take over the new server's slot. The real server is not touched.
            CloudLogger.get().warn("Denied server handshake request from §b{} §8(§b{}§8)§r: it is an old process of that server.", packet.getServerName(), sender.address());
            CloudLogger.get().debug("Handshake uuid {} does not match the expected server {}", uuid, server.uuid());
            packet.sendResponse(new ServerHandshakeResponsePacket(VerificationStatus.DENIED), sender);
            return;
        }
        PocketCloud.instance().servers().handleHandshakeReceived(server.name());
        if (PocketCloud.instance().clients().getServer(sender).isEmpty() &&
                !PocketCloud.instance().clients().isRegistered(server)) {
            if (new ServerRequestVerificationEvent(server).call().isCancelled()) {
                server.logger().warn("Denied server handshake request by event §8(§b{}§8)", sender.address());
                server.verificationStatus(VerificationStatus.DENIED);
                packet.sendResponse(new ServerHandshakeResponsePacket(VerificationStatus.DENIED), sender);
                CloudAPI.instance().events().call(new ServerVerificationDeniedEvent(server));
                return;
            }

            float elapsed = NumberUtils.formatNumber(Duration.between(server.startTime(), Instant.now()).toMillis() / 1000F, 3);

            PocketCloud.instance().clients().add(server, sender);
            CloudLogger.get().success("The server §b{} §rhas §aconnected §rto the cloud. §8(§rTook §b{}§rs§8)", server.name(), elapsed);
            PocketCloud.instance().notifications().sendNotification(NotificationType.SERVER_CONNECTED, Map.of("server", server.name()), Map.of());
            server.data().maxPlayers(packet.getMaxPlayers());
            server.data().processId(packet.getProcessId());
            server.verifiedTime(Instant.now());
            server.lastKeepAlive(Instant.now());
            server.verificationStatus(VerificationStatus.VERIFIED);
            server.addToProxies();
            server.sync();
            CloudAPI.instance().events().call(new ServerVerifiedEvent(server));
            packet.sendResponse(new ServerHandshakeResponsePacket(VerificationStatus.VERIFIED), sender);
            server.status(ServerStatus.ONLINE);
        } else {
            CloudLogger.get().warn("Denied server handshake request from §b{} §8(§b{}§8)§r, duplicate server...", packet.getServerName(), sender.address());
            server.verificationStatus(VerificationStatus.DENIED);
            packet.sendResponse(new ServerHandshakeResponsePacket(VerificationStatus.DENIED), sender);
            CloudAPI.instance().events().call(new ServerVerificationDeniedEvent(server));
        }
    }

    @PacketHandler({DisconnectPacket.class})
    public void handle(DisconnectPacket packet, ServerClient sender) {
        CloudServersHandler.handleDisconnect(sender.server(), packet.getReason());
    }

    @PacketHandler({KeepAlivePacket.class})
    public void handle(KeepAlivePacket packet, ServerClient sender) {
        var server = sender.server();
        server.lastKeepAlive(Instant.now());
        server.data().setPerformanceStats(packet.getTps(), packet.getAvgTps(), packet.getMemoryUsage(), packet.getMemoryPeak(), packet.getMemoryLimit(), packet.getCpuUsage());
    }

    @PacketHandler({ServerSaveRequestPacket.class})
    public void handle(ServerSaveRequestPacket packet, ServerClient sender) {
        var cloudServer = PocketCloud.instance().servers().get(packet.getServer());
        if (cloudServer.isEmpty()) {
            packet.sendResponse(ServerSaveResponsePacket.create(ActionFailureReason.SERVER_NOT_FOUND), sender);
            return;
        }

        PocketCloud.instance().servers().save(cloudServer.get())
                .thenSuccess(_ -> packet.sendResponse(ServerSaveResponsePacket.create(ActionFailureReason.NONE), sender))
                .failure(_ -> packet.sendResponse(ServerSaveResponsePacket.create(ActionFailureReason.REQUEST_TIMEOUT), sender));
    }

    @PacketHandler({ServerStartRequestPacket.class})
    public void handle(ServerStartRequestPacket packet, ServerClient sender) {
        var tmpl = PocketCloud.instance().templates().get(packet.getTemplateName()).orElse(null);
        if (tmpl != null) {
            if (PocketCloud.instance().servers().query(ServerSearchQuery.create().ofTemplate(tmpl)).size() < tmpl.settings().maxServerCount()) {
                // not get(): on a follower start() waits for the head, which would block the tick thread
                PocketCloud.instance().servers().start(tmpl, packet.getCount())
                        .thenSuccess(servers -> packet.sendResponse(ServerStartResponsePacket.create(ActionFailureReason.NONE, servers), sender))
                        .failure(_ -> packet.sendResponse(ServerStartResponsePacket.create(ActionFailureReason.REQUEST_TIMEOUT, List.of()), sender));
            } else {
                packet.sendResponse(ServerStartResponsePacket.create(ActionFailureReason.MAX_SERVERS_REACHED, List.of()), sender);
            }
        } else {
            packet.sendResponse(ServerStartResponsePacket.create(ActionFailureReason.TEMPLATE_NOT_FOUND, List.of()), sender);
        }
    }

    @PacketHandler({ServerStopRequestPacket.class})
    public void handle(ServerStopRequestPacket packet, ServerClient sender) {
        PocketCloud.instance().servers().stop(packet.getServer(), packet.isForcefully()).thenSuccess(c -> {
            if (c.isEmpty()) {
                packet.sendResponse(ServerStopResponsePacket.create(ActionFailureReason.SERVER_NOT_FOUND, List.of()), sender);
            } else {
                packet.sendResponse(ServerStopResponsePacket.create(ActionFailureReason.NONE, c), sender);
            }
        });
    }
}