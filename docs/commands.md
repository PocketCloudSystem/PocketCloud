# Commands

All commands are typed into the cloud console. `<...>` is required, `[...]` is optional. `help` lists every command
with its aliases, and Tab completes names and arguments. The web panel has a console page that runs the same commands.

## Servers and templates

### template (`temp`)

| Command | Description |
|---------|-------------|
| `template create` | Starts the setup (19 questions, Enter takes the default): name, lobby, min/max servers, max players, auto start, software and more |
| `template edit <template>` | Changes the settings of a template in a setup |
| `template remove <template>` | Deletes the template and its files |
| `template info <template>` | All settings of a template |
| `template list [filter]` | All templates |
| `template restart <template> [countdown_seconds]` | Rolling restart: replaces the servers one by one, after an optional countdown that is announced in game |
| `template nodes <template> [nodes]` | Shows or sets the nodes the template may run on (cluster) |
| `template staticnode <template> [node]` | Shows or sets the node that keeps the files of a static template (cluster) |
| `template history <template>` | File versions of a template (cluster) |
| `template rollback <template> <version>` | Restores an older version of the template files (cluster) |
| `template sync <status\|pause\|resume> [template]` | Status of the template replication, pause or resume it (cluster) |

The cluster subcommands are described in detail in [Cluster commands](cluster/commands.md).

### server (`srv`, `service`)

| Command | Description |
|---------|-------------|
| `server start <template> [amount]` | Starts servers of a template |
| `server stop <server> [-f]` | Stops a server. Also takes a template, group, template type or software to stop all matching servers. `-f` forces the stop |
| `server stopall [-f]` | Stops every server |
| `server dispatch <server> <command>` | Runs a command in the console of a server |
| `server save <server>` | Copies the files of a running server back into its template |
| `server info <server>` | Port, players, node, status and software of a server |
| `server screen <server>` | Shows the live console of a server, leave it with Ctrl+C or `.leave` |
| `server list [filter]` | All servers |

### group

| Command | Description |
|---------|-------------|
| `group create <name> [templates]` | Creates a group of templates |
| `group edit <group> <add\|remove> <templates>` | Adds or removes templates |
| `group remove <group>` | Deletes a group |
| `group info <group>` | Templates of a group |
| `group list` | All groups |

## Players

### player

| Command | Description |
|---------|-------------|
| `player list [filter]` | Online players |
| `player info <player>` | UUID, XUID, server and proxy of a player |
| `player kick <player> [reason]` | Kicks a player from the network |
| `player transfer <player> <server>` | Moves a player to another server |
| `player text <player> <type> <text>` | Sends a `message`, `title`, `popup`, `tip`, `action_bar` or `toast` |

### whitelist (`maintenance`, `wl`)

Players on this list may join templates that are in maintenance.

| Command | Description |
|---------|-------------|
| `whitelist add <player>` | Adds a player |
| `whitelist remove <player>` | Removes a player |
| `whitelist list` | All players on the list |

## Web panel and HTTP

### user (`users`)

Users of the [web panel](web-panel.md). Roles: `admin`, `developer` (servers, templates), `moderator` (servers,
players), `supporter` (players), `viewer` (read only).

| Command | Description |
|---------|-------------|
| `user create <name> <role>` | Creates a user and prints a generated password |
| `user role <name> <role>` | Changes the role |
| `user password <name>` | Generates a new password |
| `user remove <name>` | Deletes a user |
| `user list` | All users with their role |

## Automation and backups

### schedule (`schedules`)

| Command | Description |
|---------|-------------|
| `schedule add <cron> <command>` | Runs a console command at cron times, for example `schedule add "0 4 * * *" "template restart Lobby"` |
| `schedule list` | All scheduled commands with their id |
| `schedule remove <id>` | Removes a scheduled command |

### backup (`backups`)

| Command | Description |
|---------|-------------|
| `backup create` | Zips templates, groups and configs into `storage/backups/` |
| `backup list` | All backups |
| `backup restore <backup>` | Restores a backup |

## Cluster

### node (`nodes`, `cluster`)

| Command | Description |
|---------|-------------|
| `node list` | All nodes with health, state, load and the current head |
| `node info <node>` | Details of a node |
| `node add <node> <address> [port]` | Adds a node and writes its join token to a file |
| `node join <token>` | Joins a cluster from a running single node |
| `node remove <node>` | Removes a node from the cluster |
| `node drain <node>` / `node undrain <node>` | Stops or allows new servers on a node |
| `node cert <info\|renew> [node]` | Shows or renews node certificates |

More in [Cluster commands](cluster/commands.md) and [Cluster setup](cluster/setup.md).

## Cloud

| Command | Description |
|---------|-------------|
| `help` (`?`) | Lists all commands |
| `status` | Performance of the cloud process |
| `version` (`ver`) | Version of the cloud |
| `reload` (`rl`) | Reloads the cloud |
| `configure` (`reconfigure`, `conf`) | Runs the configuration setup again |
| `debug` | Turns debug messages on or off |
| `timings <paste\|dump>` | Writes the timings into a file or prints them |
| `clear` (`cls`) | Clears the console |
| `exit` | Stops all servers and the cloud |
