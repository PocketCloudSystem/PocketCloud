package de.pocketcloud.cloud.http.route.v1.template;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.reflect.TypeToken;
import de.pocketcloud.api.component.group.IServerGroup;
import de.pocketcloud.api.component.player.ICloudPlayer;
import de.pocketcloud.api.component.software.IServerSoftware;
import de.pocketcloud.api.component.template.ITemplate;
import de.pocketcloud.api.search.TemplateSearchQuery;
import de.pocketcloud.api.template.TemplateType;
import de.pocketcloud.api.template.util.TemplateEditData;
import de.pocketcloud.cloud.PocketCloud;
import de.pocketcloud.cloud.builder.TemplateBuilder;
import de.pocketcloud.cloud.cluster.sync.SyncUnit;
import de.pocketcloud.cloud.cluster.sync.TemplateHistory;
import de.pocketcloud.cloud.cluster.sync.TemplateReplicator;
import de.pocketcloud.cloud.console.log.CloudLogger;
import de.pocketcloud.cloud.http.annotation.*;
import de.pocketcloud.cloud.http.exception.HttpException;
import de.pocketcloud.cloud.http.io.HttpRequest;
import de.pocketcloud.cloud.http.io.HttpResponse;
import de.pocketcloud.cloud.http.util.HttpUtils;
import de.pocketcloud.cloud.server.RollingRestart;
import de.pocketcloud.cloud.template.Template;
import de.pocketcloud.common.util.FileUtils;

import java.util.Map;

@ApiVersion(1)
public final class TemplateRoutes {

    @GetRoute("/templates")
    public void list(HttpRequest request, HttpResponse response) {
        JsonObject json = new JsonObject();
        for (ITemplate template : PocketCloud.instance().templates().getAll()) {
            json.add(template.name(), templateSummary(template));
        }

        response.json(json);
    }

    /**
     * {@link de.pocketcloud.api.search.TemplateSearchQuery}
     */
    @QueryRoute("/templates")
    public void query(HttpRequest request, HttpResponse response, @RequestBody JsonObject body) {
        try {
            TemplateSearchQuery query = TemplateSearchQuery.read(HttpUtils.toMap(body));
            JsonObject json = new JsonObject();
            for (ITemplate template : PocketCloud.instance().templates().query(query)) {
                json.add(template.name(), templateSummary(template));
            }

            response.json(json);
        } catch (ClassCastException _) {
            response.badRequest("Please use the correct data types for your values.");
        }
    }

    @GetRoute("/templates/{name}")
    public void info(HttpRequest request, HttpResponse response, @PathVariable("name") String name) {
        response.json(templateInfo(requireTemplate(name)));
    }

    @PostRoute("/templates")
    public void create(HttpRequest request, HttpResponse response, @RequestBody JsonObject body) {
        String name = requireString(body, "name");
        if (PocketCloud.instance().templates().check(name)) throw new HttpException(409, "Template already exists.");

        Map<String, Object> map = FileUtils.GSON.fromJson(body, new TypeToken<Map<String, Object>>() {}.getType());
        try {
            ITemplate template;
            if (body.has("settings")) {
                template = Template.read(map);
            } else {
                // short form: name, templateType, serverSoftware and the flat settings of PATCH, the rest defaults
                TemplateType type = TemplateType.valueOf(requireString(body, "templateType").toUpperCase());
                IServerSoftware software = PocketCloud.instance().softwares().get(requireString(body, "serverSoftware"))
                        .orElseThrow(() -> new HttpException(400, "Server software not found."));
                template = TemplateBuilder.create().name(name).type(type).software(software).build();
                TemplateEditData.read(map).applyTo(template);
            }
            if (template.settings() == null || template.serverSoftware() == null) throw new HttpException(400, "Missing settings or serverSoftware.");
            PocketCloud.instance().templates().create(TemplateBuilder.of(template));
        } catch (IllegalArgumentException | ClassCastException e) {
            throw new HttpException(400, e.getMessage() == null ? "Please use the correct data types for your values." : e.getMessage());
        }
        response.json(message("Created the template."));
    }

    @PatchRoute("/templates/{name}")
    public void edit(HttpRequest request, HttpResponse response, @PathVariable("name") String name, @RequestBody JsonObject body) {
        try {
            ITemplate template = requireTemplate(name);
            TemplateEditData editData = TemplateEditData.read(FileUtils.GSON.fromJson(body, new TypeToken<Map<String, Object>>() {}.getType()));
            PocketCloud.instance().templates().edit(template, editData);
            response.json(message("Edited the template."));
        } catch (ClassCastException _) {
            response.badRequest("Please use the correct data types for your values.");
        } catch (IllegalArgumentException e) {
            response.badRequest(e.getMessage());
        }
    }

    @DeleteRoute("/templates/{name}")
    public void remove(HttpRequest request, HttpResponse response, @PathVariable("name") String name) {
        ITemplate template = requireTemplate(name);
        PocketCloud.instance().templates().delete(template); // remove() only dropped it from memory on this node
        response.json(message("Removed the template."));
    }

    /** Versions of the template files (cluster only), newest first. Answered by the head. */
    @GetRoute("/templates/{name}/history")
    public void history(HttpRequest request, HttpResponse response, @PathVariable("name") String name) {
        TemplateReplicator replicator = requireReplicator();
        SyncUnit unit = SyncUnit.parse(name);
        JsonArray records = new JsonArray();
        for (TemplateHistory.Record r : replicator.historyRecords(unit).reversed()) {
            JsonObject json = new JsonObject();
            json.addProperty("version", r.version);
            json.addProperty("time", r.time);
            json.addProperty("node", r.node);
            json.addProperty("note", r.note);
            json.addProperty("deleted", r.deleted);
            json.add("changed", HttpUtils.toElement(r.changed.stream().filter(p -> !p.endsWith("/")).toList()));
            json.add("removed", HttpUtils.toElement(r.removed.stream().filter(p -> !p.endsWith("/")).toList()));
            json.add("conflicts", HttpUtils.toElement(r.conflicts));
            records.add(json);
        }
        JsonObject json = new JsonObject();
        json.addProperty("currentVersion", replicator.headVersion(unit));
        json.add("records", records);
        response.json(json);
    }

    @PostRoute("/templates/{name}/rollback")
    public void rollback(HttpRequest request, HttpResponse response, @PathVariable("name") String name, @RequestBody JsonObject body) {
        if (!body.has("version") || !body.get("version").isJsonPrimitive()) throw new HttpException(400, "Missing field: version");
        TemplateReplicator replicator = requireReplicator();
        SyncUnit unit = SyncUnit.parse(name);
        long version = body.get("version").getAsLong();
        if (replicator.historyRecords(unit).stream().noneMatch(r -> r.version == version))
            throw new HttpException(404, "There is no version " + version + " of " + name + ".");
        replicator.rollback(unit, version, lines -> {});
        response.json(message("Rolling back " + name + " to version " + version + "."));
    }

    /** Rolling restart: replaces the servers of the template one after another. */
    /**
     * Rolling restart, optionally after a countdown: {@code {"countdown": 300, "message": "Restart in {time}"}} (both
     * optional; the players on the template's servers get the message now and again until it ends).
     */
    @PostRoute("/templates/{name}/restart")
    public void restart(HttpRequest request, HttpResponse response, @PathVariable("name") String name) {
        ITemplate template = requireTemplate(name);
        JsonObject body = request.hasBody() ? request.json() : new JsonObject();
        int countdown = body.has("countdown") ? body.get("countdown").getAsInt() : 0;
        if (countdown < 0 || countdown > 3600) throw new HttpException(400, "countdown must be 0-3600 seconds.");
        String text = body.has("message") && !body.get("message").isJsonNull() ? body.get("message").getAsString() : null;
        if (!RollingRestart.start(template, countdown, text, line -> CloudLogger.get().info(line)))
            throw new HttpException(409, "The servers of " + name + " are already being restarted.");
        response.json(message(countdown > 0 ? "Restarting the servers of " + name + " in " + countdown + " s." : "Restarting the servers of " + name + " one after another."));
    }

    /** {@code {"running": bool, "secondsLeft": n}}; secondsLeft is 0 while the servers are restarted. Answered by the head. */
    @GetRoute("/templates/{name}/restart")
    public void restartState(HttpRequest request, HttpResponse response, @PathVariable("name") String name) {
        requireTemplate(name);
        JsonObject json = new JsonObject();
        var state = RollingRestart.state(name);
        json.addProperty("running", state.isPresent());
        state.ifPresent(left -> json.addProperty("secondsLeft", left));
        response.json(json);
    }

    /** Cancels a running countdown (a restart that began goes on). */
    @DeleteRoute("/templates/{name}/restart")
    public void cancelRestart(HttpRequest request, HttpResponse response, @PathVariable("name") String name) {
        requireTemplate(name);
        if (!RollingRestart.cancel(name)) throw new HttpException(409, "No countdown is running for " + name + ".");
        response.json(message("Cancelled the restart of " + name + "."));
    }

    private TemplateReplicator requireReplicator() {
        return TemplateReplicator.get().orElseThrow(() -> new HttpException(409, "Template history is only kept in a cluster."));
    }

    private ITemplate requireTemplate(String name) {
        if (name == null || name.isBlank()) throw new HttpException(400, "Please specify a template name.");
        return PocketCloud.instance().templates().get(name).orElseThrow(() -> new HttpException(404, "Template not found."));
    }

    private String requireString(JsonObject body, String key) {
        if (!body.has(key) || !body.get(key).isJsonPrimitive()) throw new HttpException(400, "Missing field: " + key);
        return body.get(key).getAsString();
    }

    private JsonObject message(String message) {
        JsonObject json = new JsonObject();
        json.addProperty("message", message);
        return json;
    }

    private JsonObject templateInfo(ITemplate template) {
        JsonObject json = new JsonObject();
        HttpUtils.appendWritable(template, json);
        json.addProperty("playerCount", template.playerCount());
        json.add("players", HttpUtils.toElement(template.players().stream().map(ICloudPlayer::name).toList()));
        json.add("parentGroups", HttpUtils.toElement(template.parentGroups().stream().map(IServerGroup::name).toList()));
        return json;
    }

    private JsonObject templateSummary(ITemplate template) {
        JsonObject json = new JsonObject();
        json.addProperty("name", template.name());
        json.addProperty("playerCount", template.playerCount());
        json.addProperty("maxPlayers", template.settings().maxPlayerCount());
        json.addProperty("serverCount", template.serverCount());
        json.addProperty("maxServers", template.settings().maxServerCount());
        json.addProperty("lobby", template.settings().lobby());
        json.addProperty("maintenance", template.settings().maintenance());
        json.addProperty("software", template.serverSoftware().name());
        return json;
    }
}