package de.pocketcloud.cloud.http.route.v1.player;

import com.google.gson.JsonObject;
import de.pocketcloud.api.component.player.ICloudPlayer;
import de.pocketcloud.api.component.server.ICloudServer;
import de.pocketcloud.api.search.PlayerSearchQuery;
import de.pocketcloud.cloud.PocketCloud;
import de.pocketcloud.cloud.http.annotation.*;
import de.pocketcloud.cloud.http.exception.HttpException;
import de.pocketcloud.cloud.http.io.HttpRequest;
import de.pocketcloud.cloud.http.io.HttpResponse;
import de.pocketcloud.cloud.http.util.HttpUtils;
import de.pocketcloud.cloud.util.PlayerHistory;
import de.pocketcloud.shared.network.packet.type.TextType;
import com.google.gson.Gson;
import com.google.gson.JsonArray;

@ApiVersion(1)
public final class PlayerRoutes {

    private static final Gson GSON = new Gson();

    public PlayerRoutes() {
        PlayerHistory.start();
    }

    /** Known players, online and offline, last seen first: {@code ?q=<part of the name>&limit=<max, 200>}. */
    @GetRoute("/player-history")
    public void history(HttpRequest request, HttpResponse response) {
        int limit;
        try {
            limit = Math.clamp(Integer.parseInt(request.queryParam("limit", "50")), 1, 200);
        } catch (NumberFormatException e) {
            throw new HttpException(400, "limit must be a number.");
        }
        JsonArray array = new JsonArray();
        for (PlayerHistory.Record r : PlayerHistory.search(request.queryParam("q", ""), limit)) {
            JsonObject json = new JsonObject();
            json.addProperty("name", r.name);
            json.addProperty("online", r.online());
            json.addProperty("firstSeen", r.firstSeen);
            json.addProperty("lastSeen", r.lastSeen);
            json.addProperty("playtimeMs", r.playtimeMs);
            if (!r.sessions.isEmpty()) json.addProperty("server", r.sessions.getLast().server);
            array.add(json);
        }
        JsonObject result = new JsonObject();
        result.add("players", array);
        result.addProperty("total", PlayerHistory.size());
        response.json(result);
    }

    /** Per template: players, sessions, playtime, peak and playtime per UTC hour over the last {@code days} (1-30, 7). */
    @GetRoute("/player-stats")
    public void stats(HttpRequest request, HttpResponse response) {
        int days;
        try {
            days = Math.clamp(Integer.parseInt(request.queryParam("days", "7")), 1, 30);
        } catch (NumberFormatException e) {
            throw new HttpException(400, "days must be a number.");
        }
        long now = System.currentTimeMillis();
        JsonObject json = new JsonObject();
        json.addProperty("days", days);
        json.add("templates", GSON.toJsonTree(PlayerHistory.stats(now - days * 86_400_000L, now)));
        response.json(json);
    }

    /** One player with the last 30 sessions. */
    @GetRoute("/player-history/{name}")
    public void historyOf(HttpRequest request, HttpResponse response, @PathVariable("name") String name) {
        PlayerHistory.Record r = PlayerHistory.get(name).orElseThrow(() -> new HttpException(404, "Player was never seen."));
        JsonObject json;
        synchronized (PlayerHistory.class) {
            json = GSON.toJsonTree(r).getAsJsonObject();
        }
        JsonArray sessions = json.getAsJsonArray("sessions");
        while (sessions.size() > 30) sessions.remove(0); // the file keeps more for the statistics
        json.addProperty("online", r.online());
        response.json(json);
    }

    @GetRoute("/players")
    public void list(HttpRequest request, HttpResponse response) {
        JsonObject result = new JsonObject();
        for (ICloudPlayer player : PocketCloud.instance().players().getAll()) {
            result.add(player.name(), playerSummary(player));
        }

        response.json(result);
    }

    /**
     * {@link de.pocketcloud.api.search.PlayerSearchQuery}
     */
    @QueryRoute("/players")
    public void query(HttpRequest request, HttpResponse response, @RequestBody JsonObject body) {
        try {
            PlayerSearchQuery query = PlayerSearchQuery.read(HttpUtils.toMap(body));
            JsonObject json = new JsonObject();
            for (ICloudPlayer player : PocketCloud.instance().players().query(query)) {
                json.add(player.name(), playerSummary(player));
            }

            response.json(json);
        } catch (ClassCastException _) {
            response.badRequest("Please use the correct data types for your values.");
        }
    }

    @GetRoute("/players/{name}")
    public void info(HttpRequest request, HttpResponse response, @PathVariable("name") String name) {
        ICloudPlayer player = requirePlayer(name);
        response.json(playerInfo(player));
    }

    @PostRoute("/players/{name}/kick")
    public void kick(HttpRequest request, HttpResponse response, @PathVariable("name") String name, @RequestBody JsonObject body) {
        ICloudPlayer player = requirePlayer(name);
        String reason = optionalString(body, "reason", "");
        String disconnectScreenMessage = optionalString(body, "disconnectScreenMessage", "");

        player.kick(reason, disconnectScreenMessage);
        response.json(message("Kicked the player."));
    }

    @PostRoute("/players/{name}/text")
    public void text(HttpRequest request, HttpResponse response, @PathVariable("name") String name, @RequestBody JsonObject body) {
        ICloudPlayer player = requirePlayer(name);
        String typeName = requireString(body, "type");
        String messageTitle = optionalString(body, "title", "");
        String messageBody = optionalString(body, "body", !messageTitle.isEmpty() ? messageTitle : "");
        int fadeIn = optionalInt(body, "fadeIn", 1);
        int stay = optionalInt(body, "stay", 0);
        int fadeOut = optionalInt(body, "fadeOut", 1);

        TextType type;
        try {
            type = TextType.valueOf(typeName.toUpperCase());
        } catch (IllegalArgumentException e) {
            throw new HttpException(400, "Invalid type name: " + typeName);
        }

        switch (type) {
            case MESSAGE -> player.sendMessage(messageBody);
            case POPUP -> player.sendPopup(messageTitle, messageBody);
            case TIP -> player.sendTip(messageBody);
            case TITLE -> player.sendTitle(messageTitle, messageBody);
            case ACTION_BAR -> player.sendActionbarMessage(messageBody, fadeIn, stay, fadeOut);
            case TOAST -> player.sendToast(messageTitle, messageBody);
        }

        response.json(message("Attempted to text the player."));
    }

    @PostRoute("/players/{name}/transfer")
    public void transfer(HttpRequest request, HttpResponse response, @PathVariable("name") String name, @RequestBody JsonObject body) {
        ICloudPlayer player = requirePlayer(name);
        String serverName = requireString(body, "server");

        ICloudServer server = PocketCloud.instance().servers().get(serverName)
                .orElseThrow(() -> new HttpException(400, "Server not found."));

        player.transfer(server);
        response.json(message("Attempted to transfer the player."));
    }

    private ICloudPlayer requirePlayer(String name) {
        if (name == null || name.isBlank()) throw new HttpException(400, "Please specify a player name.");
        return PocketCloud.instance().players().get(name)
                .orElseThrow(() -> new HttpException(404, "Player not found."));
    }

    private String requireString(JsonObject body, String key) {
        if (!body.has(key) || !body.get(key).isJsonPrimitive()) throw new HttpException(400, "Missing field: " + key);
        return body.get(key).getAsString();
    }

    private String optionalString(JsonObject body, String key, String defaultValue) {
        if (body == null || !body.has(key)) return defaultValue;
        return body.get(key).getAsString();
    }

    private Integer optionalInt(JsonObject body, String key, Integer defaultValue) {
        if (body == null || !body.has(key)) return defaultValue;
        return body.get(key).getAsInt();
    }

    private JsonObject message(String message) {
        JsonObject json = new JsonObject();
        json.addProperty("message", message);
        return json;
    }

    private JsonObject playerSummary(ICloudPlayer player) {
        JsonObject json = new JsonObject();
        json.addProperty("name", player.name());
        json.addProperty("xboxUserId", player.xboxUserId());
        json.addProperty("server", player.currentServerName());
        json.addProperty("proxy", player.currentProxyName());
        return json;
    }
    
    private JsonObject playerInfo(ICloudPlayer player) {
        JsonObject json = new JsonObject();
        json.addProperty("name", player.name());
        json.addProperty("uniqueId", player.uniqueId().toString());
        json.addProperty("xboxUserId", player.xboxUserId());
        json.addProperty("protocolVersion", player.protocolVersion());
        json.addProperty("gameVersion", player.gameVersion());
        json.addProperty("server", player.currentServerName());
        json.addProperty("proxy", player.currentProxyName());
        return json;
    }
}