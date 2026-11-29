# Getting started

From an empty folder to a running network with a proxy and a lobby in about five minutes.

## Requirements

| | |
|---|---|
| Java | **Java 25** (`java -version`) |
| OS | Linux. Other systems may work but are not tested |
| Memory | Enough for your servers: 1024 MB per server by default, set per template |
| Ports | UDP `19132` for players, TCP `3656` on `127.0.0.1` for the bridge (nothing to open) |

You do **not** need to download PowerNukkitX, WaterdogPE or the bridge plugin: the cloud downloads them on the first
start and keeps them up to date.

## Quickstart

```bash
mkdir pocketcloud && cd pocketcloud
curl -LO https://github.com/PocketCloudSystem/PocketCloud/releases/download/latest-core/pocketcloud.jar
java -jar pocketcloud.jar
```

The first start takes a few seconds while the software is downloaded. Then type in the cloud console:

```text
template create      # name: Proxy, Enter for the defaults, software: waterdogpe-latest
template create      # name: Lobby, lobby: yes, Enter for the rest, software: powernukkitx-latest
server list          # Proxy-1 and Lobby-1 are ONLINE
```

Connect with Minecraft Bedrock to `<your ip>:19132`. You land on the lobby through the proxy.

![Quickstart in the console](images/quickstart.gif)

## The template setup

`template create` asks 19 questions. Enter takes the default that is shown. The important ones:

| Question | Meaning |
|----------|---------|
| Name | Servers are named `<Name>-1`, `<Name>-2`, ... |
| Lobby | Players are sent to lobby templates when they join or their server stops |
| Min. / max. servers | The cloud always keeps the minimum running. With a player load threshold (e.g. 75 %) it starts another server when the servers are that full, up to the maximum |
| Max. players | Players per server |
| Static | A static server keeps its files (worlds, data) across restarts. Normal servers start from a fresh copy of the template every time |
| Shut down at 0 players | Stops servers that stay empty for a while |
| Memory | RAM per server in MB (default 1024) |
| Software | `waterdogpe-latest` for a proxy, `powernukkitx-latest` (or `-nightly`) for game servers |

Change a template later with `template edit <name>` or in the [web panel](web-panel.md).

## Where things are

| Path | Contents |
|------|----------|
| `templates/<name>/` | Files every server of the template starts with. Put plugins into `templates/<name>/plugins/` and worlds into `templates/<name>/worlds/` |
| `storage/configs/` | `config.yml`, `http.yml`, `server_settings.yml`, `node.yml`, ... |
| `storage/plugins/` | Cloud plugins (they run inside the cloud, not on the servers) |
| `storage/logs/` | Cloud logs |
| `tmp/` | Folders of the running servers, deleted after shutdown by default |

After changing files in `templates/`, run `template restart <name>` to replace the running servers one by one.

## Web panel and HTTP API

1. In `storage/configs/http.yml` set `enabled: true` (default address `127.0.0.1`, port `8080`).
2. `reload` or restart the cloud.
3. `user create <name> admin` prints a password.
4. Open `http://127.0.0.1:8080/cloud/panel/` and sign in.

Put the panel behind a reverse proxy with HTTPS (or turn on `ssl` in `http.yml`) before you open it to the internet.
See [Web panel](web-panel.md) and [HTTP API](http-api.md).

## Next steps

- [Commands](commands.md): every console command
- [Web panel](web-panel.md): the browser interface
- [Cluster](cluster/README.md): run the network on several machines
- [Discord](https://discord.gg/3HbPEpaE3T): questions and support
