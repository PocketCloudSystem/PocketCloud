package de.pocketcloud.cloud.http.route.v1.server;

import com.google.gson.JsonObject;
import de.pocketcloud.cloud.http.exception.HttpException;
import de.pocketcloud.cloud.http.io.HttpRequest;
import de.pocketcloud.cloud.server.util.ResourceLimits;

/** {@code {"cpuPercent": 150, "memoryMb": 2048}} for server and node limits; 0 or missing = no limit. */
public final class LimitsJson {

    private LimitsJson() {
    }

    public static ResourceLimits.Limits read(HttpRequest request) {
        JsonObject body = request.json();
        if (body == null) throw new HttpException(400, "Missing JSON body.");
        int cpu = body.has("cpuPercent") ? body.get("cpuPercent").getAsInt() : 0;
        int memory = body.has("memoryMb") ? body.get("memoryMb").getAsInt() : 0;
        if (cpu < 0 || cpu > 100_000 || memory < 0) throw new HttpException(400, "Limits must be 0 (none) or positive.");
        if (memory > 0 && memory < 128) throw new HttpException(400, "Memory limits under 128 MB would kill the server.");
        return new ResourceLimits.Limits(cpu, memory);
    }

    public static JsonObject write(ResourceLimits.Limits limits) {
        JsonObject json = new JsonObject();
        json.addProperty("cpuPercent", limits.cpuPercent());
        json.addProperty("memoryMb", limits.memoryMb());
        return json;
    }
}
