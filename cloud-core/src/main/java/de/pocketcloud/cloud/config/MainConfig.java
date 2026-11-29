package de.pocketcloud.cloud.config;

import de.pocketcloud.api.config.ICloudConfig;
import de.pocketcloud.cloud.config.sub.*;
import de.pocketcloud.cloud.console.log.CloudLogger;
import eu.okaeri.configs.OkaeriConfig;
import eu.okaeri.configs.annotation.Comment;
import eu.okaeri.configs.annotation.Exclude;
import lombok.Getter;
import lombok.Setter;
import lombok.experimental.Accessors;

import java.util.List;

@Getter
@Setter
@Accessors(fluent = true)
public final class MainConfig extends OkaeriConfig implements ICloudConfig {

    @Exclude
    public static List<String> AVAILABLE_PROVIDERS = List.of("json", "mysql");

    @Comment({"The name of the cloud."})
    private String cloudName = "main-cloud";

    @Comment({"The language used in-game."})
    private String language = "en_US";

    @Comment({"The data provider used for storing data.", "Available providers are: json, mysql"})
    private String provider = "json";

    @Comment({"Whether the recorded timings should be written into a file on cloud shutdown."})
    private boolean writeTimingsOnShutdown = true;

    @Comment({"Whether the cloud should check for updates on startup.", "Only applies to cloud updates."})
    private boolean checkForUpdates = true;

    @Comment({"Whether the cloud should check your server properties/config for updates on startup."})
    private boolean checkProperties = true;

    @Comment({"Custom locations of storage folders. Relative paths start in the cloud folder, absolute paths can point anywhere.", "Changes need a restart."})
    private PathsConfiguration paths = new PathsConfiguration();

    @Exclude // own file, see PocketCloud#loadConfigs
    private BackupConfiguration backups = new BackupConfiguration();

    @Comment({"bStats.org usage statistics."})
    private BStatsConfiguration bStats = new BStatsConfiguration();

    @Comment({"The network configuration for the cloud."})
    private NetworkConfiguration network = new NetworkConfiguration();

    @Exclude // own file, see PocketCloud#loadConfigs
    private HttpServerConfiguration httpServer = new HttpServerConfiguration();

    @Exclude // own file, see PocketCloud#loadConfigs
    private MySqlConfiguration mysqlSettings = new MySqlConfiguration();

    @Exclude // own file, see PocketCloud#loadConfigs
    private RedisConfiguration redis = new RedisConfiguration();

    @Exclude // own file, see PocketCloud#loadConfigs
    private ClusterConfiguration cluster = new ClusterConfiguration();

    @Override
    public void validate() {
        if (!AVAILABLE_PROVIDERS.contains(provider.toLowerCase())) {
            provider = "json";
            CloudLogger.get().warn("Invalid provider given in config, reset to default... §8(§bjson§8)");
        }

        paths.validate();
        network.validate();
        bStats.validate();
    }
}