# Web panel

PocketCloud ships a small web interface in `pocketcloud.jar`. It runs on the HTTP server of the cloud, so there is
nothing extra to install.

## Opening it

1. In `storage/configs/http.yml` set `enabled: true` and pick `address` and `port`.
2. Restart the cloud (or `reload`).
3. Open `http://<address>:<port>/cloud/panel/` (`/cloud` is the `routePrefix` of `http.yml`).
4. Create a user in the cloud console with `user create <name> admin` and sign in with the printed password.

In a cluster every node with HTTP enabled serves the panel. Each node shows the whole cluster; actions are forwarded
to the head or the node that runs a server, like the [HTTP API](cluster/http-api.md#forwarding-rules).

## Pages

| Page | What you can do |
|------|-----------------|
| Overview | Players, servers, templates, uptime, charts of the last 24 h (players, servers, CPU, memory), CPU/memory/TPS of this cloud process, nodes of the cluster |
| Console | The cloud console of the node you are connected to: live log, run any cloud command (confirmations are answered with `y`/`n`). Commands from the panel are logged as `[Panel] > ...` |
| Servers | Filter, start servers of a template, stop all; per server: live data, save, stop, force stop, live console with commands, server files (read only) |
| Templates | Create with a wizard (preset Lobby/Minigame/Static/Proxy/Empty, software, plugins from the plugin library), edit all settings (incl. `nodes`/`staticNode`), start a server, rolling restart, delete; browse, edit, upload and delete the template files (text files up to 1 MB open in an editor, Ctrl+S saves); file history with rollback (cluster) |
| Groups | Create, delete, add and remove templates |
| Players | Live map (node → server → players), search through every player ever seen (also offline) with playtime and the last 30 sessions; online players: send a message/popup/title/..., transfer, kick |
| Maintenance | Players that may join templates in maintenance: add, remove |
| Nodes | State, load, version, drain/undrain (cluster) |
| Schedules | Scheduled console commands: add with a cron time, remove |
| Backups | Create, restore (the zips stay on the node: they contain secrets) |
| Plugins | Cloud plugins of this node: enable, disable |
| Crashes | Crash reports of servers, per node |
| Users | Panel users and their permissions (only with `admin`) |

The charts are sampled once a minute by the node you are connected to and kept in memory, so they start empty
after a restart. CPU and memory are those of that node's cloud process; players and servers count the whole cluster.

The buttons at the top switch between light and dark (default: the system setting) and between German and
English (default: the browser language). Both choices are kept in the browser. Messages from the server stay English.

## Player history

Every node checks the player list every 10 seconds and records who was on which server, from when to when. In a
cluster every node knows all players, so each node keeps the full history in `storage/internal/players/history.json`
(saved once a minute and on shutdown). Per player it keeps first/last seen, total playtime and the last 30 sessions.
A node that was offline misses what happened meanwhile.

## Template wizard and plugin library

The wizard on the Templates page creates a template in four steps: a preset (Lobby, Minigame, Static, Proxy or
Empty: only sets template settings such as player and server counts, all of which can be changed afterwards), the
name and software, plugins, and a summary.

The plugins come from the plugin library: every file (`.phar`, `.jar`) or folder in `storage/server-plugins/` of
the node the panel is connected to. The wizard copies the chosen ones into `plugins/` of the new template. In a
cluster the copy waits until the new template has reached that node (a few seconds) and is then replicated like
any other template change, so the library only has to exist on the nodes people use the panel on.

## Resource limits

CPU and memory limits for servers (Linux only):

- **Per server** (server page, *Limits*): CPU in percent of one core (150 = 1.5 cores) and memory in MB. They apply at
  once and last until the server stops. Needs the `servers` right.
- **Per node** (Nodes page, *Limits for all servers*): caps all servers of the node together. Saved in `node.yml`
  (`serversCpuLimit`, `serversMemoryLimitMb`) and applied at once. Needs `admin`.

Each node picks the first method that works and shows it on both pages (*Enforced with*):

| Method | Needs | CPU | Memory |
|--------|-------|-----|--------|
| cgroups | root, cgroup v1 or v2 | exact | hard |
| systemd (user) | no root; systemd user manager with cgroup v2 (most current distros; for a cloud without a login session enable lingering: `loginctl enable-linger <user>`) | exact | hard |
| CPU cores (taskset) | no root, no cgroups, `taskset` (util-linux) | whole cores: 150 % becomes 2 cores; servers are pinned to cores and spread over them; the node limit is the set of cores all servers share (the last cores of the machine) | not limited: use the template's `maxMemory` |

The environment variable `POCKETCLOUD_LIMITS` (`cgroup`, `systemd`, `affinity`, `none`) forces a method. With cgroups each
node uses its own group `pocketcloud-<node>` with one subgroup per server; with systemd the slice
`pocketcloud_<node>.slice` with one scope per server. So two nodes on one machine do not share limits. Above a memory
limit the kernel kills the server, so keep it above the template's `maxMemory` (heap) plus some overhead. If no method
works, the pages say why.

## Users and roles

The panel only accepts panel users (the auth-key still works for the REST API as bearer token). Manage them in the
cloud console:

| Command | |
|---------|--|
| `user create <name> <role>` | Creates the user and prints a random password once (it also lands in the log file) |
| `user role <name> <role>` | Changes the role; the user is signed out |
| `user password <name>` | Prints a new random password; the user is signed out |
| `user remove <name>` | Deletes the user |
| `user list` | Users and roles |

Admins can do the same on the *Users* page. Everyone changes their own password with the key next to their name.
Passwords have at least 8 characters and are stored as PBKDF2 hashes in `storage/internal/panel/users.json`.

Every user may look at everything; the role decides what they may change:

| Role | May change |
|------|------------|
| `admin` | Everything, including users, nodes, backups, schedules, plugins and the cloud console |
| `developer` | Servers, templates and their files, groups, maintenance |
| `moderator` | Servers, players |
| `supporter` | Players (message, transfer, kick) |
| `viewer` | Nothing |

Missing rights answer `403`. In a cluster the users are the same on every node: a change on any node goes to the
head, which sends the list to all nodes (a role change or removal signs the user out everywhere). On the first start
after the update, the users of the nodes are merged into the head's list if the head has none yet. Sessions stay per
node, so you sign in again when you open another node's panel.

## Security

- The password is only sent once at login. The browser then holds a session cookie (`HttpOnly`, `SameSite=Strict`,
  12 hours, `Secure` when TLS is on). Sessions live in memory: a restart signs everyone out.
- Requests that change something also need the header `X-PocketCloud-Panel`, which other websites cannot set
  (CSRF protection).
- 5 wrong logins per minute and address are allowed, then login answers `429`.
- Without TLS the password and the cookie travel in plain text. Outside a trusted network enable TLS in `http.yml` or put
  a reverse proxy with HTTPS in front.

## Building

The panel is built by Maven (`frontend-maven-plugin`): it downloads Node.js into `target/`, runs `npm ci` and
`npm run build` in `cloud-core/src/main/panel`, and puts the result into the jar under `panel/`.

```bash
mvn package                    # with panel
mvn package -DskipPanel        # without; /cloud/panel/ then answers 404
```

The first build needs internet access (Node.js and npm packages). With `-DskipPanel` after an earlier build, run
`mvn clean` too, otherwise the old panel files stay in `target/classes`.

Developing the panel with hot reload:

```bash
cd cloud-core/src/main/panel
npm install
PANEL_TARGET=http://127.0.0.1:8080 npm run dev   # proxies /cloud/... to a running cloud
```

The panel uses Preact and Vite, no other runtime dependencies.
