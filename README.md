<div align="center">

# PocketCloud

**A cloud system for Minecraft Bedrock networks.**
Runs your [PowerNukkitX](https://github.com/PowerNukkitX/PowerNukkitX) servers and [WaterdogPE](https://github.com/WaterdogPE/WaterdogPE)
proxies from templates, starts more when players come and stops them when they leave. One jar, on one machine or many.

[![Release](https://img.shields.io/github/v/release/PocketCloudSystem/PocketCloud?filter=core-*&display_name=tag&include_prereleases&label=release)](https://github.com/PocketCloudSystem/PocketCloud/releases/tag/latest-core)
[![Java 25](https://img.shields.io/badge/Java-25-orange?logo=openjdk&logoColor=white)](https://adoptium.net/)
[![License](https://img.shields.io/github/license/PocketCloudSystem/PocketCloud)](LICENSE)
[![bStats servers](https://img.shields.io/bstats/servers/28627?label=servers)](https://bstats.org/plugin/server-implementation/PocketCloud/28627)
[![bStats players](https://img.shields.io/bstats/players/28627?label=players)](https://bstats.org/plugin/server-implementation/PocketCloud/28627)
[![Discord](https://img.shields.io/badge/Discord-join-5865F2?logo=discord&logoColor=white)](https://discord.gg/3HbPEpaE3T)

[Wiki](https://github.com/PocketCloudSystem/PocketCloud/wiki) ·
[Getting started](docs/getting-started.md) ·
[Commands](docs/commands.md) ·
[Web panel](docs/web-panel.md) ·
[Cluster](docs/cluster/README.md) ·
[Discord](https://discord.gg/3HbPEpaE3T)

<img src="docs/images/quickstart.gif" alt="From an empty folder to a proxy and a lobby in the PocketCloud console" width="820">

</div>

## What is PocketCloud?

You describe a kind of server once, as a **template** (a lobby, a BedWars round, a proxy), and PocketCloud does the
rest: it downloads the server software, copies the template into a fresh folder, picks a port, starts the server,
connects it to the proxy and moves players to a lobby. When servers fill up it starts more, when they are empty it
stops them, when one crashes it starts a replacement.

**For whom:** owners of Bedrock networks with more than one server, from a lobby plus a few minigames on a single
VPS to a network spread over several machines.

## Quickstart

You need **Java 25** on Linux.

```bash
curl -LO https://github.com/PocketCloudSystem/PocketCloud/releases/download/latest-core/pocketcloud.jar
java -jar pocketcloud.jar
# in the cloud console:
template create   # name: Proxy, Enter for the defaults, software: waterdogpe-latest
template create   # name: Lobby, lobby: yes, Enter for the rest, software: powernukkitx-latest
```

Connect to `<your ip>:19132`. That's a running network with a proxy and a lobby.
[Getting started](docs/getting-started.md) explains each step, the template setup and how to enable the web panel.

## Why PocketCloud?

|  | Servers by hand | PocketCloud |
|---|---|---|
| New server | Copy a folder, change the port, add it to the proxy config, start it in a `screen` | Happens on its own when players need one |
| Updates | Download PowerNukkitX/WaterdogPE yourself | Software and bridge plugin are downloaded and updated by the cloud |
| Change a plugin | Copy it into every server folder | Put it into the template, `template restart Lobby` replaces the servers one by one |
| Crash | You notice when players complain | The crash is logged and the template's minimum servers are started again |
| Overview | SSH into the machine | Console, web panel and HTTP API |
| Second machine | Start over | `node add`, the cluster shares templates and spreads the servers |

## Features

- **Templates and auto scaling:** minimum and maximum servers, start more at a player load threshold, stop empty ones,
  static servers that keep their worlds, maintenance mode, boot priority
- **Proxy integration:** servers register with WaterdogPE on their own, players go to the least full lobby
- **Web panel** built into the jar: live overview, console, servers with live console and files, template wizard and
  file editor, players (also offline, with playtime), statistics, schedules, backups, users with roles
  ([docs](docs/web-panel.md))

<p align="center">
  <img src="docs/images/panel-overview.png" alt="Web panel overview with players, servers and charts" width="820">
</p>

- **Cluster:** several machines as one network, with a head node elected automatically, template replication with
  history and rollback, mutual TLS between nodes and no database needed ([docs](docs/cluster/README.md))
- **HTTP API** for your own tools and bots ([docs](docs/http-api.md))
- **Plugin API** for cloud plugins and for server plugins through the bridge
- **Operations:** rolling restarts with an in-game countdown, cron schedules for console commands, backups,
  crash reports, Prometheus metrics, player history

| Template wizard | Players |
|---|---|
| <img src="docs/images/panel-template-wizard.png" alt="Template wizard in the web panel" width="400"> | <img src="docs/images/panel-players.png" alt="Players page in the web panel" width="400"> |

## Requirements

- **Java 25** (for example [Temurin](https://adoptium.net/))
- **Linux**. Other systems may work but are not tested
- RAM for your servers (1024 MB per server by default, set per template)
- UDP port `19132` open for players

PowerNukkitX, WaterdogPE and the bridge plugin are downloaded by the cloud.

## Status

PocketCloud for Java is a complete rewrite, not a continuation of the PHP V4, and it is new (version 1.0.0). Expect
rough edges and report them, the cluster especially: test it
before you move a production network onto several machines.
Releases: [`latest-core`](https://github.com/PocketCloudSystem/PocketCloud/releases/tag/latest-core) (the cloud) and
[`latest-bridge`](https://github.com/PocketCloudSystem/PocketCloud/releases/tag/latest-bridge) (the server plugin,
downloaded automatically).

The old PHP version for PocketMine-MP lives on the branch [`v4`](https://github.com/PocketCloudSystem/PocketCloud/tree/v4);
its documentation is under **Legacy PHP** in the wiki.

## Documentation

Everything is in the [wiki](https://github.com/PocketCloudSystem/PocketCloud/wiki). The wiki is generated from
[`docs/`](docs/README.md) on every push to `main`, so a pull request can change both code and docs.

## Contributing

Bug reports, ideas and pull requests are welcome.

1. Look at the [issues](https://github.com/PocketCloudSystem/PocketCloud/issues), or open one before a big change
   so we can agree on the approach.
2. Build with Java 25 and Maven: `mvn -B install` (`-DskipPanel` skips the web panel build, which needs no local
   Node.js but takes a while). Tests: `mvn -B -DskipPanel test`. The jar ends up in `target/cloud-core/compiled/`.
3. Open a pull request against `main`. Keep one change per pull request and update `docs/` when behaviour changes.

Questions about the code: [Discord](https://discord.gg/3HbPEpaE3T).

## License

[Apache License 2.0](LICENSE)
