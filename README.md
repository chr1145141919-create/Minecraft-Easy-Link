# Minecraft Easy Link (MCEL)

**English** | [简体中文](README.zh-CN.md)

A Minecraft Java Edition mod that integrates EasyTier for multiplayer. After the host or server starts a tunnel, other players join by entering a `<name>.mcel` address in the vanilla multiplayer screen. Supports Minecraft 26.2 on both the client and the server.

## Version 0.3.0

- Minecraft: 26.2
- Fabric Loader: 0.19.0 or newer
- Java: 25 or newer
- Mod ID: `mcel`

Download the compiled mod from GitHub Releases and put `mcel-0.3.0.jar` into the `mods` folder of your Minecraft instance. A compatible Fabric Loader is required, and every player needs the same mod version.

> 0.3.0 is not compatible with 0.2.5. All players must use 0.3.0.
> The JAR bundles the EasyTier engine (WebAssembly), the WASI runtime and some Fabric API modules. No separate EasyTier installation, TUN adapter or administrator privileges are needed.

## Differences from 0.2.5

0.3.0 rewrites the networking layer. Bundled EasyTier native executables are no longer used; the mod runs the EasyTier engine directly inside the JVM (the Chicory WASI runtime loading the official `wasm32-wasip1` core). External `easytier-core`, `easytier-cli` and the SOCKS5 proxy are gone, and the JAR shrinks from 69 MB to 4.6 MB.

The standalone MCEL multiplayer screens are removed. `.mcel` addresses are handled directly by the vanilla Multiplayer → Add Server screen, and only private servers show a password box. Opening a singleplayer world to LAN shares it automatically and prints the address in chat.

The old `mcel npublic` command is now `mcel server public`, `mcel net create` now takes `<password> [server name]`, and `mcel net rename` is new.

## Usage

Server:

1. Create a network and choose a password: `mcel net create <password> [server name]`. The server name is 2–10 characters (letters, digits, underscore); if omitted, the current server name is used.
2. Start the tunnel: `mcel tstart`. To start it automatically with the server, run `mcel auto start on`.
3. Friends open Multiplayer → Add Server and enter the `<server name>.mcel` address printed by the server, then enter the password when prompted.

Public network: run `mcel server public` to toggle public mode. It uses the shared `mcel-public` network, so anyone who knows the address can join without a password. Duplicate public server names are rejected.

Singleplayer: after choosing Open to LAN, MCEL shares the world automatically and prints `<name>.<port>.mcel` in chat. Friends join with that address; no password is needed.

## Address format

- `<name>.<port>.mcel`: full form, e.g. `alice.54321.mcel`
- `<name>.mcel`: shorthand, port defaults to 25565

The server always exposes virtual port 25565 and bridges it to its real local port, so the server address normally omits the port.

## Commands

- `mcel net create <password> [server name]`: create a network (picks the lowest-latency public node)
- `mcel net rename <server name>`: rename the network
- `mcel node list` / `mcel node set <uri>`: list or change the public node
- `mcel tstart [alias]` / `mcel tstop` / `mcel trestart`: start, stop or restart the tunnel
- `mcel rename <alias>`: change the server name / virtual address name
- `mcel auto start on|off`: toggle auto-start
- `mcel server public`: toggle public network mode
- `mcel status`: show status and node checks
- `mcel peers`: list connected peers
- `mcel version` / `mcel help(or mcel)`: version information and help

## Source code

Java and Kotlin files live under `src/main/java` (`.kt` files follow the same package layout). The source archive states it was decompiled with CFR 0.152. As a result of decompilation, some Kotlin files contain the placeholder type name `Pzqksx` where the original code used `String`; this comes from the archive itself.

## License

This project is licensed under the MIT License. Third-party components, EasyTier-related files and the bundled WebAssembly build may be subject to their own licenses; please comply with them as well.
