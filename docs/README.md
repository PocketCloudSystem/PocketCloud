# PocketCloud documentation

PocketCloud is a cloud system for Minecraft Bedrock networks. It starts, stops and scales
[PowerNukkitX](https://github.com/PowerNukkitX/PowerNukkitX) servers and [WaterdogPE](https://github.com/WaterdogPE/WaterdogPE)
proxies from templates, on one machine or on a cluster of machines.

These pages describe the Java version (branch `main`, version 1.0.0 and up). The pages of the old PHP version are under
**Legacy PHP** in the sidebar.

## Start here

| Page | Contents |
|------|----------|
| [Getting started](getting-started.md) | Requirements, quickstart, the template setup, where files are, enabling the panel |
| [Commands](commands.md) | Every console command |
| [Web panel](web-panel.md) | The browser interface: servers, templates, players, statistics, console |
| [HTTP API](http-api.md) | REST endpoints for your own tools and bots |

## Cluster

Run one network on several machines. Every machine runs the same `pocketcloud.jar`; no database or external service
is needed.

| Page | Contents |
|------|----------|
| [Cluster](cluster/README.md) | Overview of all cluster pages and a quick start |
| [Setup](cluster/setup.md) | Requirements, ports and creating a cluster step by step |
| [Configuration](cluster/configuration.md) | `node.yml`, `config.yml`, `cluster.yml`, `redis.yml`, bStats |
| [Templates & replication](cluster/templates.md) | How template files reach every node, history, rollback |
| [Scheduling](cluster/scheduling.md) | How the head picks a node, drain mode |
| [Failures & recovery](cluster/failures.md) | What happens when a node or the head goes down |
| [Security](cluster/security.md) | mTLS, join tokens, certificates |
| [Plugin API](cluster/plugin-api.md) | Nodes in the plugin API |
| [Upgrading](cluster/upgrading.md) | From one machine to a cluster |
| [Troubleshooting](cluster/troubleshooting.md) | Common log messages and what to do |
| [Known limitations](cluster/limitations.md) | What the cluster does not do yet |

## Help

Questions and support on [Discord](https://discord.gg/3HbPEpaE3T). Bugs and ideas as
[GitHub issues](https://github.com/PocketCloudSystem/PocketCloud/issues).
