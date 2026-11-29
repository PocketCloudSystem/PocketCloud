package de.pocketcloud.cloud.config.sub;

import de.pocketcloud.api.config.ICloudConfig;
import eu.okaeri.configs.OkaeriConfig;
import eu.okaeri.configs.annotation.Comment;
import lombok.Getter;
import lombok.Setter;
import lombok.experimental.Accessors;

import java.util.UUID;

@Getter
@Setter
@Accessors(fluent = true)
public final class BStatsConfiguration extends OkaeriConfig implements ICloudConfig {

    @Comment({"Send anonymous usage statistics to bStats.org (players, servers, version). In a cluster only the head sends."})
    private boolean enabled = true;

    @Comment({"Random id of this cloud on bStats. Don't share it."})
    private String serverUuid = UUID.randomUUID().toString();

    @Comment({"Log failed requests to bStats."})
    private boolean logFailedRequests = false;

    @Comment({"Log the data sent to bStats."})
    private boolean logSentData = false;

    @Comment({"Log the response of bStats."})
    private boolean logResponseStatusText = false;

    @Override
    public void validate() {
        try {
            UUID.fromString(serverUuid);
        } catch (IllegalArgumentException | NullPointerException e) {
            serverUuid = UUID.randomUUID().toString();
        }
    }
}
