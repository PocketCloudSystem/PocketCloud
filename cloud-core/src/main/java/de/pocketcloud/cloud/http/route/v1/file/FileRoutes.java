package de.pocketcloud.cloud.http.route.v1.file;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import de.pocketcloud.cloud.PocketCloud;
import de.pocketcloud.cloud.cluster.sync.SyncUnit;
import de.pocketcloud.cloud.cluster.sync.TemplateReplicator;
import de.pocketcloud.cloud.http.annotation.*;
import de.pocketcloud.cloud.http.exception.HttpException;
import de.pocketcloud.cloud.http.io.HttpRequest;
import de.pocketcloud.cloud.http.io.HttpResponse;
import de.pocketcloud.cloud.server.CloudServer;
import de.pocketcloud.cloud.template.Template;
import de.pocketcloud.cloud.util.PocketCloudPaths;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.Comparator;
import java.util.Set;
import java.util.stream.Stream;

/**
 * Files of templates (read/write, replicated in a cluster like any local change), of running servers (read only,
 * answered by the node that runs the server) and crash reports of the answering node.
 */
@ApiVersion(1)
public final class FileRoutes {

    /** Written by the cloud into every server folder; holds the cloud network key, so it never leaves the node. */
    private static final Set<String> SECRET = Set.of(".env");

    /** Bigger files are not served or accepted (the HTTP server aggregates at most 10 MB per request). */
    private static final long MAX_FILE_BYTES = 10L * 1024 * 1024;

    // ------------------------------------------------------------------ templates

    @GetRoute("/templates/{name}/files")
    public void templateRead(HttpRequest request, HttpResponse response, @PathVariable("name") String name) {
        read(templateRoot(name), request.queryParam("path", ""), response);
    }

    @PutRoute("/templates/{name}/files")
    public void templateWrite(HttpRequest request, HttpResponse response, @PathVariable("name") String name) {
        Path file = resolve(templateRoot(name), request.queryParam("path", ""));
        if (file.equals(templateRoot(name)) || Files.isDirectory(file)) throw new HttpException(400, "Not a file path.");
        byte[] data = request.bodyBytes();
        if (data.length > MAX_FILE_BYTES) throw new HttpException(413, "Files over 10 MB cannot be uploaded here.");
        try {
            Files.createDirectories(file.getParent());
            Path tmp = file.resolveSibling("." + file.getFileName() + ".panel-tmp");
            Files.write(tmp, data);
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            throw new HttpException(500, "Could not write the file: " + e.getMessage());
        }
        response.json(message("Saved " + relative(templateRoot(name), file) + "."));
    }

    @PostRoute("/templates/{name}/files/mkdir")
    public void templateMkdir(HttpRequest request, HttpResponse response, @PathVariable("name") String name) {
        Path dir = resolve(templateRoot(name), request.queryParam("path", ""));
        try {
            Files.createDirectories(dir);
        } catch (IOException e) {
            throw new HttpException(500, "Could not create the folder: " + e.getMessage());
        }
        response.json(message("Created " + relative(templateRoot(name), dir) + "."));
    }

    @DeleteRoute("/templates/{name}/files")
    public void templateDelete(HttpRequest request, HttpResponse response, @PathVariable("name") String name) {
        Path root = templateRoot(name);
        Path target = resolve(root, request.queryParam("path", ""));
        if (target.equals(root)) throw new HttpException(400, "The template folder itself cannot be deleted here.");
        if (!Files.exists(target, LinkOption.NOFOLLOW_LINKS)) throw new HttpException(404, "No such file.");
        try (Stream<Path> walk = Files.walk(target)) {
            for (Path p : walk.sorted(Comparator.reverseOrder()).toList()) Files.delete(p);
        } catch (IOException e) {
            throw new HttpException(500, "Could not delete: " + e.getMessage());
        }
        response.json(message("Deleted " + relative(root, target) + "."));
    }

    /** Copies plugins from the plugin library ({@link #pluginLibrary()}) into {@code plugins/} of the template. */
    @PostRoute("/templates/{name}/files/plugins")
    public void templatePlugins(HttpRequest request, HttpResponse response, @PathVariable("name") String name, @RequestBody JsonObject body) {
        if (body == null || !body.has("plugins") || !body.get("plugins").isJsonArray()) throw new HttpException(400, "Missing field: plugins");
        Path library = pluginLibrary();
        Path target = templateRoot(name).resolve("plugins");
        // a new template gets its first cluster version a few seconds after creation; earlier copies would be replaced
        if (TemplateReplicator.get().map(r -> !r.replicated(SyncUnit.parse(name))).orElse(false))
            throw new HttpException(409, "The template is not replicated yet, try again in a few seconds.");
        int copied = 0;
        for (var element : body.getAsJsonArray("plugins")) {
            if (!element.isJsonPrimitive()) throw new HttpException(400, "plugins must be a list of names.");
            Path source = resolve(library, element.getAsString());
            if (source.equals(library) || !Files.exists(source)) throw new HttpException(400, "Not in the plugin library: " + element.getAsString());
            Path dest = target.resolve(library.relativize(source).toString());
            try (Stream<Path> walk = Files.walk(source)) {
                for (Path p : walk.toList()) {
                    Path to = dest.resolve(source.relativize(p).toString());
                    if (Files.isDirectory(p)) Files.createDirectories(to);
                    else {
                        Files.createDirectories(to.getParent());
                        Files.copy(p, to, StandardCopyOption.REPLACE_EXISTING);
                    }
                }
                copied++;
            } catch (IOException e) {
                throw new HttpException(500, "Could not copy " + element.getAsString() + ": " + e.getMessage());
            }
        }
        response.json(message("Copied " + copied + " plugin(s)."));
    }

    /** Plugins people can pick for templates: files and folders in {@code storage/server-plugins} of this node. */
    @GetRoute("/server-plugins")
    public void pluginLibraryList(HttpRequest request, HttpResponse response) {
        Path library = pluginLibrary();
        JsonArray array = new JsonArray();
        try {
            Files.createDirectories(library);
            try (Stream<Path> list = Files.list(library)) {
                for (Path p : list.sorted().toList()) {
                    JsonObject json = new JsonObject();
                    json.addProperty("name", p.getFileName().toString());
                    json.addProperty("directory", Files.isDirectory(p));
                    if (!Files.isDirectory(p)) json.addProperty("size", Files.size(p));
                    array.add(json);
                }
            }
        } catch (IOException e) {
            throw new HttpException(500, "Could not read the plugin library: " + e.getMessage());
        }
        JsonObject json = new JsonObject();
        json.add("plugins", array);
        json.addProperty("folder", library.toString());
        response.json(json);
    }

    private static Path pluginLibrary() {
        return PocketCloudPaths.storage().with("server-plugins").asPath().toAbsolutePath().normalize();
    }

    // ------------------------------------------------------------------ servers and crashes

    @GetRoute("/servers/{name}/files")
    public void serverRead(HttpRequest request, HttpResponse response, @PathVariable("name") String name) {
        if (!(PocketCloud.instance().servers().get(name).orElse(null) instanceof CloudServer server))
            throw new HttpException(404, "Server not found.");
        if (server.remote()) throw new HttpException(503, "The node of " + name + " did not take the request.");
        read(server.path(), request.queryParam("path", ""), response);
    }

    /** Crash reports of this node (in a cluster: of the servers that ran here). */
    @GetRoute("/crashes")
    public void crashes(HttpRequest request, HttpResponse response) {
        read(PocketCloudPaths.storage().crashes().server().asPath(), request.queryParam("path", ""), response);
    }

    // ------------------------------------------------------------------ helpers

    private static Path templateRoot(String name) {
        var template = PocketCloud.instance().templates().get(name).orElseThrow(() -> new HttpException(404, "Template not found."));
        return ((Template) template).path().toAbsolutePath().normalize();
    }

    /** Resolves a client path inside root; anything leaving it (.., absolute paths, symlinks) is refused. */
    static Path resolve(Path root, String relative) {
        Path base = root.toAbsolutePath().normalize();
        String clean = relative == null ? "" : relative.replace('\\', '/').replaceAll("^/+", "");
        Path path = base.resolve(clean).normalize();
        if (!path.startsWith(base)) throw new HttpException(400, "Path outside of the folder.");
        for (Path part : base.relativize(path)) {
            if (SECRET.contains(part.toString())) throw new HttpException(403, part + " is not available here (it contains secrets).");
        }
        try {
            if (Files.exists(path) && Files.exists(base) && !path.toRealPath().startsWith(base.toRealPath()))
                throw new HttpException(400, "Path outside of the folder.");
        } catch (IOException e) {
            throw new HttpException(400, "Invalid path.");
        }
        return path;
    }

    private static void read(Path root, String relative, HttpResponse response) {
        Path path = resolve(root, relative);
        try {
            if (Files.isDirectory(path) || path.equals(root.toAbsolutePath().normalize())) {
                JsonArray entries = new JsonArray();
                if (Files.isDirectory(path)) {
                    try (Stream<Path> list = Files.list(path)) {
                        for (Path p : list.filter(x -> !SECRET.contains(x.getFileName().toString())).sorted(Comparator.comparing((Path x) -> !Files.isDirectory(x)).thenComparing(x -> x.getFileName().toString().toLowerCase())).toList()) {
                            BasicFileAttributes attrs = Files.readAttributes(p, BasicFileAttributes.class);
                            JsonObject entry = new JsonObject();
                            entry.addProperty("name", p.getFileName().toString());
                            entry.addProperty("dir", attrs.isDirectory());
                            entry.addProperty("size", attrs.isDirectory() ? 0 : attrs.size());
                            entry.addProperty("modified", attrs.lastModifiedTime().toMillis());
                            entries.add(entry);
                        }
                    }
                }
                JsonObject json = new JsonObject();
                json.addProperty("path", relative(root, path));
                json.add("entries", entries);
                response.json(json);
                return;
            }
            if (!Files.isRegularFile(path)) throw new HttpException(404, "No such file.");
            if (Files.size(path) > MAX_FILE_BYTES) throw new HttpException(413, "The file is over 10 MB.");
            response.header("Content-Disposition", "inline; filename=\"" + path.getFileName().toString().replace("\"", "") + "\"");
            response.bytes("application/octet-stream", Files.readAllBytes(path));
        } catch (IOException e) {
            throw new HttpException(500, "Could not read: " + e.getMessage());
        }
    }

    private static String relative(Path root, Path path) {
        return root.toAbsolutePath().normalize().relativize(path).toString().replace('\\', '/');
    }

    private static JsonObject message(String message) {
        JsonObject json = new JsonObject();
        json.addProperty("message", message);
        return json;
    }
}
