package de.pocketcloud.cloud.util;

import de.pocketcloud.cloud.PocketCloud;
import de.pocketcloud.cloud.config.sub.BStatsConfiguration;
import de.pocketcloud.cloud.console.log.CloudLogger;
import org.bstats.MetricsBase;
import org.bstats.charts.SimplePie;
import org.bstats.charts.SingleLineChart;

/** bStats.org usage statistics, sent with the official bStats MetricsBase (same service id as the PHP version). */
public final class CloudMetrics {

    private static MetricsBase metrics;

    private CloudMetrics() {
    }

    public static synchronized void start() {
        BStatsConfiguration config = PocketCloud.instance().config().bStats();
        if (!config.enabled() || metrics != null) return;
        PocketCloud cloud = PocketCloud.instance();
        // the service is registered on bStats as a "bukkit" plugin, like the PHP version did
        metrics = new MetricsBase(
                "bukkit", config.serverUuid(), VersionInfo.METRICS_ID, true,
                platform -> platform
                        .appendField("playerAmount", cloud.players().getAll().size())
                        .appendField("onlineMode", 1)
                        .appendField("bukkitVersion", VersionInfo.VERSION)
                        .appendField("bukkitName", "PocketCloud")
                        .appendField("javaVersion", System.getProperty("java.version"))
                        .appendField("osName", System.getProperty("os.name"))
                        .appendField("osArch", System.getProperty("os.arch"))
                        .appendField("osVersion", System.getProperty("os.version"))
                        .appendField("coreCount", Runtime.getRuntime().availableProcessors()),
                service -> service.appendField("pluginVersion", VersionInfo.VERSION),
                // players and servers are known cluster-wide, so only the head reports them
                // (not via the enabled supplier: false there stops bStats for good, and the head can change)
                submit -> {
                    if (cloud.cluster().isHead()) submit.run();
                },
                () -> true,
                (msg, e) -> CloudLogger.get().warn("{}§8: §c{}", msg, e.getMessage()),
                msg -> CloudLogger.get().info("{}", msg),
                config.logFailedRequests(), config.logSentData(), config.logResponseStatusText(),
                true // not a plugin, so there is no other bStats copy to clash with
        );
        metrics.addCustomChart(new SingleLineChart("players", () -> cloud.players().getAll().size()));
        metrics.addCustomChart(new SingleLineChart("managed_servers", () -> cloud.servers().getAll().size()));
        metrics.addCustomChart(new SimplePie("version", () -> VersionInfo.VERSION));
    }

    public static synchronized void stop() {
        if (metrics != null) metrics.shutdown();
        metrics = null;
    }
}
