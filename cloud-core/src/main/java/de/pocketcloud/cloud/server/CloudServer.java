package de.pocketcloud.cloud.server;

import com.google.gson.reflect.TypeToken;
import de.pocketcloud.api.CloudAPI;
import de.pocketcloud.api.component.group.IServerGroup;
import de.pocketcloud.api.component.player.ICloudPlayer;
import de.pocketcloud.api.component.server.ICloudServer;
import de.pocketcloud.api.component.software.IServerSoftware;
import de.pocketcloud.api.component.template.ITemplate;
import de.pocketcloud.api.network.packet.ClientboundPacket;
import de.pocketcloud.api.search.ServerSearchQuery;
import de.pocketcloud.api.server.ServerStatus;
import de.pocketcloud.api.sync.SyncingElement;
import de.pocketcloud.api.template.TemplateType;
import de.pocketcloud.cloud.PocketCloud;
import de.pocketcloud.cloud.cache.NotificationListCache;
import de.pocketcloud.cloud.cache.WhitelistCache;
import de.pocketcloud.cloud.cluster.ClusterNodeProvider;
import de.pocketcloud.cloud.cluster.NodeHandle;
import de.pocketcloud.cloud.cluster.ServerAddresses;
import de.pocketcloud.cloud.cluster.bridge.BridgeClusterModule;
import de.pocketcloud.cloud.cluster.recovery.ServerRecovery;
import de.pocketcloud.cloud.cluster.state.ClusterStateStore;
import de.pocketcloud.cloud.cluster.state.StateKeys;
import de.pocketcloud.cloud.console.log.CloudLogger;
import de.pocketcloud.cloud.console.log.def.PrefixedLogger;
import de.pocketcloud.cloud.event.impl.server.ServerPrepareEvent;
import de.pocketcloud.cloud.event.impl.server.ServerSaveEvent;
import de.pocketcloud.cloud.event.impl.server.ServerSendCommandEvent;
import de.pocketcloud.cloud.event.impl.server.ServerStopEvent;
import de.pocketcloud.cloud.network.client.ServerClient;
import de.pocketcloud.cloud.server.util.CloudServerStorage;
import de.pocketcloud.cloud.server.util.LatestPacketInfo;
import de.pocketcloud.cloud.server.util.ServerCommandExecutionRequest;
import de.pocketcloud.cloud.server.util.ServerLogStream;
import de.pocketcloud.cloud.template.Template;
import de.pocketcloud.cloud.util.PocketCloudPaths;
import de.pocketcloud.common.cache.LocalCache;
import de.pocketcloud.common.concurrent.Promise;
import de.pocketcloud.common.config.Config;
import de.pocketcloud.common.config.exception.UnsupportedFileExtensionException;
import de.pocketcloud.common.config.type.EnvironmentConfigType;
import de.pocketcloud.common.lifecycle.Tickable;
import de.pocketcloud.common.serialization.MapperUtils;
import de.pocketcloud.common.serialization.annotation.MapCreator;
import de.pocketcloud.common.serialization.annotation.MapKey;
import de.pocketcloud.common.util.ArrayUtils;
import de.pocketcloud.common.util.FileUtils;
import de.pocketcloud.common.util.StringUtils;
import de.pocketcloud.network.packet.impl.DisconnectPacket;
import de.pocketcloud.network.packet.impl.ProxyRegisterServerPacket;
import de.pocketcloud.network.packet.impl.ProxyUnregisterServerPacket;
import de.pocketcloud.network.packet.impl.SyncPacket;
import de.pocketcloud.network.packet.impl.request.client.CommandExecuteRequestPacket;
import de.pocketcloud.network.packet.impl.response.client.CommandExecuteResponsePacket;
import de.pocketcloud.shared.component.BaseCloudServer;
import de.pocketcloud.shared.component.data.CloudServerData;
import de.pocketcloud.shared.component.storage.BaseCloudServerStorage;
import de.pocketcloud.shared.event.server.ServerChangedStatusEvent;
import de.pocketcloud.shared.event.server.ServerStartingEvent;
import de.pocketcloud.shared.network.packet.type.NotificationType;
import de.pocketcloud.shared.network.packet.type.ServerCommandExecutionResult;
import de.pocketcloud.shared.network.packet.type.ServerDisconnectReason;
import de.pocketcloud.shared.sync.SyncType;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.Setter;
import lombok.experimental.Accessors;
import lombok.extern.slf4j.Slf4j;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.*;


@Slf4j
@Getter
@Accessors(fluent = true, chain = false)
public final class CloudServer extends BaseCloudServer implements Tickable, SyncingElement<CloudServer> {

    private static final Set<CompletableFuture<Void>> PENDING_SAVES = ConcurrentHashMap.newKeySet();

    /**
     * Only meant for the SyncPacket
     */
    @Getter(AccessLevel.NONE)
    private transient boolean markedForRemoval = false;

    private transient final Map<String, ServerCommandExecutionRequest> commandExecutionOrders = new ConcurrentHashMap<>();

    private transient boolean pidLookupDone = false;
    private transient long lastPidLookupTime = 0;
    private transient int lastPidLookupCounter = 0;

    private final transient LatestPacketInfo latestPacketInfo = new LatestPacketInfo();

    private final transient PrefixedLogger logger = CloudLogger.prefixed("§b" + name());
    @Setter
    private transient Instant lastKeepAlive = null;
    private transient Instant stopTime = null;
    private transient Config mainProperties = null;

    @Setter
    private transient long queuedAt = 0;

    /**
     * The node that runs this server. {@code null} means this node (servers created here).
     */
    @Setter
    private transient volatile String nodeName = null;

    @MapCreator
    public CloudServer(
            @MapKey(name = "id") int id,
            @MapKey(name = "uuid") UUID uuid,
            @MapKey(name = "templateName") String templateName,
            @MapKey(name = "data") CloudServerData data,
            @MapKey(name = "storage", impl = CloudServerStorage.class) BaseCloudServerStorage storage
    ) {
        super(id, uuid, templateName, data, storage);
    }

    public CloudServer markForRemoval() {
        this.markedForRemoval = true;
        return this;
    }

    @Override
    public void syncIn(CloudServer data) {}

    @Override
    public void syncOut() {
        SyncPacket.create(SyncType.SERVER, data -> data.writeAll(this, markedForRemoval)).broadcast();
        if (remote()) return; // the owning node publishes the state of its servers

        publishState();
        PocketCloud.instance().cluster().broadcastServerState(this, markedForRemoval);
    }

    /**
     * Whether this server runs on another node (then it is only a data object here).
     */
    public boolean remote() {
        String node = nodeName;
        return node != null && !node.equals(PocketCloud.instance().cluster().nodeName());
    }

    /**
     * Also carries the node, so bridges and plugins know where the server runs ({@code ICloudServer.node()}).
     */
    @Override
    public Map<String, Object> write() {
        Map<String, Object> document = MapperUtils.toMap(this);
        document.put("node", node().name());
        return document;
    }

    /**
     * Document sent to other nodes and stored in the shared state.
     */
    public Map<String, Object> writeForCluster() {
        Map<String, Object> document = new HashMap<>(write());
        document.put("node", node().name());
        return FileUtils.GSON.fromJson(
                FileUtils.GSON.toJson(document),
                new TypeToken<Map<String, Object>>() {}.getType());
    }

    /**
     * Builds the local data object for a server of another node.
     */
    public static CloudServer fromCluster(Map<String, Object> document) {
        Map<String, Object> copy = new HashMap<>(document);
        Object node = copy.remove("node");
        CloudServer server = MapperUtils.fromMap(copy, CloudServer.class);
        server.nodeName = node == null ? null : node.toString();
        return server;
    }

    /**
     * Mirrors this server into the shared cluster state (or removes it, once marked for removal).
     */
    public void publishState() {
        ClusterStateStore state = PocketCloud.instance().cluster().state();
        String nodeName = node().name();
        if (markedForRemoval) {
            state.remove(StateKeys.SERVERS, name());
            state.removeFromSet(StateKeys.nodeServers(nodeName), name());
            return;
        }

        state.put(StateKeys.SERVERS, name(), writeForCluster());
        state.addToSet(StateKeys.nodeServers(nodeName), name());
    }

    @Override
    public void tick(long currentTick) {
        if (startTime == null || remote()) return;
        if (status.isStarting()) {
            if (!pidLookupDone && data.processId() == null && (lastPidLookupTime == 0 || (System.currentTimeMillis() - lastPidLookupTime) >= 1500) && lastPidLookupCounter < 5) {
                lastPidLookupTime = System.currentTimeMillis();
                lastPidLookupCounter++;
                node().lookupPid(this).thenSuccess(pid -> {
                    if (pid.isPresent()) {
                        logger.debug("pid-Lookup succeeded after {} tries, set pid to {}", lastPidLookupCounter, pid.get());
                        pidLookupDone = true;
                        data.processId(pid.get());
                    }
                });
            }

            if ((startTime.toEpochMilli() + (template().settings().startupTimeout() * 1000L)) < System.currentTimeMillis()) {
                CloudServersHandler.handleStartFailure(this, null, false);
            } else if (pidLookupDone && !node().processExists(this)) {
                CloudServersHandler.handleStartFailure(this, null, false);
            }
        } else if (status.isOnline()) {
            for (Map.Entry<String, ServerCommandExecutionRequest> entry : commandExecutionOrders.entrySet()) {
                ServerCommandExecutionRequest request = entry.getValue();
                if ((request.time() + 5000L) <= System.currentTimeMillis()) {
                    request.promise().reject(new TimeoutException("Request timed out"));
                    commandExecutionOrders.remove(entry.getKey());
                }
            }

            int baseTimeout = template().settings().startupTimeout();
            double tps = PocketCloud.instance().performanceStats().currentTPS();
            double loadFactor = Math.max(1.0, 20 / Math.max(1.0, tps));
            int effectiveTimeout = (int) (baseTimeout * loadFactor);
            Instant lastKeepAliveTime = lastKeepAlive == null ? startTime : lastKeepAlive;
            if (Duration.between(lastKeepAliveTime, Instant.now()).compareTo(Duration.ofSeconds(effectiveTimeout)) > 0) {
                CloudServersHandler.handleTimeout(this);
            }
        } else if (status.isStopping()) {
            if ((stopTime.toEpochMilli() + (template().settings().shutdownTimeout() * 1000L)) <= System.currentTimeMillis()) {
                CloudServersHandler.handleStopTimeout(this);
            }
        }
    }

    public Promise<Void> prepare() {
        new ServerPrepareEvent(this).call();
        return node().prepare(this);
    }

    private void createCloudEnvironmentConfig() {
        try {
            Config config = new Config(path().resolve(".env"), new EnvironmentConfigType());
            config.setAll(ArrayUtils.orderedMap(
                    "server-name", name(),
                    "template-name", templateName,
                    "server-uuid", uuid.toString(),
                    "cloud-language", PocketCloud.instance().config().language(),
                    "server-timeout", template().settings().startupTimeout(),
                    "network-reconnect-timeout", ServerRecovery.reconnectTimeoutSeconds(),
                    "cloud-path", System.getProperty("user.dir"),
                    "network-address", PocketCloud.instance().config().network().address(),
                    "network-port", PocketCloud.instance().config().network().port(),
                    "network-auth-key", PocketCloud.instance().network().authToken(),
                    "network-encryption", PocketCloud.instance().network().encryption(),
                    "network-packet-size-limit", PocketCloud.instance().network().packetSizeLimit()
            ));
            config.save();
        } catch (IOException | UnsupportedFileExtensionException e) {
            CloudServersHandler.handleStartFailure(this, e, false);
        }
    }

    public CloudServer start() {
        startTime = Instant.now();
        CloudAPI.instance().events().call(new ServerStartingEvent(this));
        createCloudEnvironmentConfig();
        status(ServerStatus.STARTING);
        CloudLogger.get().info("§aStarting §b{} §8[§ruuid={}, path={}, port={}§8]§r...", name(), uuid.toString(), path().toString(), data.port());
        PocketCloud.instance().notifications().sendNotification(NotificationType.SERVER_STARTING, Map.of("server", name()), Map.of());
        return this;
    }

    public void boot() {
        node().boot(this)
                .thenSuccess(pid -> CloudServersHandler.handleStartSuccess(this, pid.orElse(null)))
                .failure(t -> CloudServersHandler.handleStartFailure(this, t, true));
    }

    public void stop(boolean force) {
        if (remote()) {
            PocketCloud.instance().cluster().forwardStop(nodeName, name(), force);
            return;
        }

        new ServerStopEvent(this, force).call();
        PocketCloud.instance().notifications().sendNotification(NotificationType.SERVER_STOPPING, Map.of("server", name()), Map.of());
        stopTime = Instant.now();

        if (!force && status() == ServerStatus.PENDING) {
            // not booted yet: there is no process to ask, so drop it before the start queue boots it
            CloudLogger.get().info("§cStopped §b{} §rbefore it was started.", name());
            status(ServerStatus.OFFLINE);
            remove();
        } else if (force) {
            CloudLogger.get().info("§cStopped §b{} §rforcefully.", name());
            status(ServerStatus.OFFLINE);
            kill();
            remove();
            deleteTmpDir();
        } else {
            CloudLogger.get().info("§cStopping §b{}§r...", name());
            status(ServerStatus.STOPPING);
            sendPacket(DisconnectPacket.create(ServerDisconnectReason.SERVER_SHUTDOWN));
        }
    }

    public void stop() {
        stop(false);
    }

    public void saveLogFiles() {
        Path logFileLocation = logFilePath();
        if (!Files.exists(logFileLocation)) return;

        String formatted = DateTimeFormatter.ofPattern("yyyy-MM-dd_HH:mm:ss.SSS_z")
                .format(startTime.atZone(ZoneId.systemDefault()));
        try {
            PocketCloud.instance().cluster().templateStorage()
                    .archiveLog(templateName(), formatted + "_" + logFileLocation.getFileName().toString() + ".log", logFileLocation);
        } catch (IOException e) {
            CloudLogger.get().exception("Failed to copy log file", e);
        }
    }

    public Promise<Void> save() {
        if (new ServerSaveEvent(this).call().isCancelled())
            return Promise.rejected(new RuntimeException("Event cancelled"));

        return node().saveFiles(this);
    }

    public void deleteTmpDir() {
        if (!template().settings().saveOnShutdown()) {
            deleteTmpDir0();
            return;
        }

        CompletableFuture<Void> done = save().toCompletableFuture().handle((_, t) -> {
            try {
                if (t == null) {
                    deleteTmpDir0();
                } else {
                    Throwable cause = t instanceof CompletionException && t.getCause() != null ? t.getCause() : t;
                    CloudLogger.get().exception("Failed to save server §b{}§r, moving data to backups", cause, name());
                    preserveAfterFailedSave();
                }
            } catch (Exception e) {
                CloudLogger.get().exception("Failed to clean up server §b{}", e, name());
            }
            return null;
        });

        PENDING_SAVES.add(done);
        done.whenComplete((_, _) -> PENDING_SAVES.remove(done));
    }

    private void preserveAfterFailedSave() {
        saveLogFiles();
        Path src = path();
        if (template().settings().staticServers() || !Files.exists(src)) return; // static: Verzeichnis ist das Original

        Path dst = PocketCloudPaths.storage().backups().with("failed-save_" + name() + "_" + uuid).asPath();
        FileUtils.createDir(dst);
        FileUtils.copyDirectory(src, dst, Set.of());
        FileUtils.removeDirectory(src);
        CloudLogger.get().warn("Data of §b{}§r was moved to §b{}§r.", name(), dst.toString());
    }

    private void deleteTmpDir0() {
        saveLogFiles();
        if (!template().settings().staticServers() && template().settings().deleteOnStop()) {
            CloudLogger.get().debug("Removed server directory {}", path().toString());
            FileUtils.removeDirectory(path());
        }
    }

    public void remove() {
        PocketCloud.instance().servers().remove(this);
        PocketCloud.instance().clients().remove(this);

        if (template().templateType() == TemplateType.SERVER) {
            removeFromProxies();
        }
    }

    public void kill() {
        node().kill(this);
    }

    public Promise<ServerCommandExecutionResult> dispatch(String commandLine) {
        if (remote()) {
            return BridgeClusterModule.get()
                    .map(module -> module.dispatch(this, commandLine))
                    .orElseGet(() -> Promise.rejected(new IllegalStateException("Node " + nodeName + " is not reachable")));
        }

        Optional<ServerClient> client = client();
        if (client.isEmpty()) return Promise.rejected(new IllegalStateException("Not verified yet"));
        if (new ServerSendCommandEvent(this, commandLine).call().isCancelled())
            return Promise.rejected(new RuntimeException("Event cancelled"));
        String id = "command-" + StringUtils.generate(10);
        Promise<ServerCommandExecutionResult> promise = new Promise<>();
        CommandExecuteRequestPacket.create(commandLine, id).sendRequest(client.get()).then(response -> {
            if (response instanceof CommandExecuteResponsePacket p) {
                promise.resolve(p.getCommandExecutionResult());
            } else {
                promise.reject(new IllegalStateException("Received unexpected response: " + response.getClass().getName()));
            }

            commandExecutionOrders.remove(id);
        }).failure((_, e, reason) -> promise.reject(Objects.requireNonNullElseGet(e, () -> new RuntimeException("RequestActionFailureReason: " + reason.name()))));

        commandExecutionOrders.put(id, new ServerCommandExecutionRequest(id, promise, System.currentTimeMillis()));

        return promise;
    }

    public void addToProxies() {
        if (template().templateType() == TemplateType.SERVER) {
            ProxyRegisterServerPacket.create(this).broadcast(e -> e.templateType(TemplateType.SERVER));
        }
    }

    public void removeFromProxies() {
        if (template().templateType() == TemplateType.SERVER) {
            ProxyUnregisterServerPacket.create(this).broadcast(e -> e.templateType(TemplateType.SERVER));
        }
    }

    public void sync() {
        List<ClientboundPacket> syncPackets = new ArrayList<>(List.of(
                PocketCloud.instance().libraries().buildSyncPacket(this),
                LocalCache.get(WhitelistCache.class).buildSyncPacket(),
                LocalCache.get(NotificationListCache.class).buildSyncPacket(),
                SyncPacket.create(SyncType.LANGUAGE, pData -> {
                    pData.write(PocketCloud.instance().language().current().id());
                    pData.write(PocketCloud.instance().language().current().messages());
                }),
                SyncPacket.create(SyncType.SERVERS, pData -> pData.write(PocketCloud.instance().servers().getAll().stream().map(ICloudServer::write).toList())),
                SyncPacket.create(SyncType.TEMPLATES, pData -> pData.write(PocketCloud.instance().templates().getAll().stream().map(ITemplate::write).toList())),
                SyncPacket.create(SyncType.PLAYERS, pData -> pData.write(PocketCloud.instance().players().getAll().stream().map(ICloudPlayer::write).toList())),
                SyncPacket.create(SyncType.SERVER_GROUPS, pData -> pData.write(PocketCloud.instance().serverGroups().getAll().stream().map(IServerGroup::write).toList())),
                SyncPacket.create(SyncType.SOFTWARES, pData -> pData.write(PocketCloud.instance().softwares().getAll().stream().map(IServerSoftware::write).toList())),
                new ClusterNodeProvider(PocketCloud.instance().cluster()).buildSyncPacket()
        ));

        if (template().templateType().isProxy()) {
            for (ICloudServer subServer : PocketCloud.instance().servers().query(ServerSearchQuery.create().ofType(TemplateType.SERVER))) {
                if (subServer.status().isOnline()) {
                    syncPackets.add(ProxyRegisterServerPacket.create(subServer));
                }
            }
        }

        for (ClientboundPacket packet : syncPackets) {
            sendPacket(packet);
        }
    }

    public CompletableFuture<Void> sendPacket(ClientboundPacket packet) {
        if (remote()) {
            // The bridge of this server is connected to its own node: relay the packet there.
            return BridgeClusterModule.get()
                    .map(module -> module.relay(this, packet))
                    .orElseGet(() -> CompletableFuture.failedFuture(new IllegalStateException("Node " + nodeName + " is not reachable")));
        }
        if (client().isEmpty()) return CompletableFuture.failedFuture(new RuntimeException("Client is empty"));
        return client().get().sendPacket(packet);
    }

    public CompletableFuture<Void> sendDelayedPacket(ClientboundPacket packet, long delay, TimeUnit unit) {
        if (client().isEmpty()) return CompletableFuture.failedFuture(new RuntimeException("Client is empty"));
        return client().get().sendDelayedPacket(packet, delay, unit);
    }

    public CompletableFuture<Void> sendDelayedPacket(ClientboundPacket packet, long ticks) {
        if (client().isEmpty()) return CompletableFuture.failedFuture(new RuntimeException("Client is empty"));
        return client().get().sendDelayedPacket(packet, ticks);
    }

    @Override
    public void status(ServerStatus status) {
        ServerStatus oldStatus = this.status;
        this.status = status;
        syncOut();
        CloudAPI.instance().events().call(new ServerChangedStatusEvent(this, oldStatus, status));
    }

    public List<String> retrieveLogs() {
        return node().readLogs(this).orElse(null);
    }

    public ServerLogStream openLogStream() {
        return new ServerLogStream(this);
    }

    public boolean isAlive() {
        return node().isProcessAlive(this);
    }

    /**
     * The node this server runs on.
     */
    public NodeHandle node() {
        return PocketCloud.instance().cluster().nodeOf(this);
    }

    @Override
    public CloudServerStorage storage() {
        return (CloudServerStorage) super.storage;
    }

    @Override
    public Template template() {
        return (Template) super.template();
    }

    public Path path() {
        if (template().settings().staticServers())
            return PocketCloudPaths.storage().staticServers().with(name()).asPath();
        return PocketCloudPaths.tmp().with(name() + "_" + uuid.toString()).asPath();
    }

    /**
     * The address the server process binds to. Not to be confused with {@code data().address()},
     * which is the public address other servers and proxies use to reach this server.
     */
    public String bindAddress() {
        return ServerAddresses.bindAddress(template().templateType());
    }

    public Path logFilePath() {
        return path().resolve(template().serverSoftware().config().relativeLogFileLocation());
    }

    public Config properties() throws UnsupportedFileExtensionException, IOException {
        if (mainProperties == null) {
            mainProperties = new Config(path().resolve(template().serverSoftware().config().mainConfigurationFile()));
        }

        return mainProperties;
    }

    public Optional<ServerClient> client() {
        return PocketCloud.instance().clients().get(this);
    }

    public static CloudServer read(Map<String, Object> data) {
        return MapperUtils.fromMap(data, CloudServer.class);
    }

    public static void awaitPendingSaves(Duration timeout) {
        CompletableFuture.allOf(PENDING_SAVES.toArray(CompletableFuture[]::new))
                .orTimeout(timeout.toMillis(), TimeUnit.MILLISECONDS)
                .exceptionally(_ -> null)
                .join();
    }
}