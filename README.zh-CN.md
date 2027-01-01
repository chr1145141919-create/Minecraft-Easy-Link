# Minecraft Easy Link (MCEL)

[English](README.md) | **简体中文**

集成 EasyTier 的 Minecraft Java Edition 联机模组。房主或服务端开启隧道后，其他玩家在原版多人游戏界面填入 `<名字>.mcel` 地址即可加入。支持 Minecraft 26.2，客户端和服务端均可使用。

## 0.3.0 版本

- Minecraft：26.2
- Fabric Loader：0.19.0 或更高版本
- Java：25 或更高版本
- 模组 ID：`mcel`

请从 GitHub Releases 下载编译模组，并将 `mcel-0.3.0.jar` 放入 Minecraft 实例的 `mods` 文件夹。需要安装兼容的 Fabric Loader，好友也需要安装同一版本的模组。

> 0.3.0 与 0.2.5 不兼容，所有玩家都需要使用 0.3.0。
> 此 JAR 内含 EasyTier 引擎（WebAssembly）、WASI 运行时和部分 Fabric API 组件，不需要另外安装 EasyTier，也不需要 TUN 网卡或管理员权限。

## 与 0.2.5 的区别

0.3.0 重写了网络层，不再使用内置的 EasyTier 原生可执行文件，改为在 JVM 内直接运行 EasyTier 引擎（Chicory WASI 运行时加载官方 `wasm32-wasip1` 核心）。模组不再需要外部 `easytier-core`、`easytier-cli` 和 SOCKS5 代理，JAR 也从 69 MB 降到 4.6 MB。

客户端不再有独立的「MCEL联机」界面，`.mcel` 地址直接集成在原版「多人游戏 → 添加服务器」中，只有私有服务器会弹出一个密码输入框。单人游戏「对局域网开放」后会自动共享，并在聊天栏给出地址。

旧的 `mcel npublic` 命令改为 `mcel server public`，`mcel net create` 的参数顺序改为 `<密码> [服务器名]`，并新增 `mcel net rename`。

## 使用

服务端：

1. 创建网络并设置密码：`mcel net create <密码> [服务器名]`。服务器名限 2–10 个字符（字母、数字、下划线），不填则沿用当前服务器名。
2. 开启隧道：`mcel tstart`。需要随服务端自动开启时执行 `mcel auto start on`。
3. 好友在「多人游戏 → 添加服务器」中填写服务端输出的 `<服务器名>.mcel`，按提示输入密码即可。

公共网络：执行 `mcel server public` 切换公共模式。开启后使用共享的 `mcel-public` 网络，任何人知道地址就能加入，不需要密码。重名的公共服务器会被拒绝。

单人游戏：选择「对局域网开放」后，MCEL 会自动共享并在聊天栏输出 `<名字>.<端口>.mcel`，好友填入该地址即可加入，不需要密码。

## 地址格式

- `<名字>.<端口>.mcel`：完整形式，例如 `alice.54321.mcel`
- `<名字>.mcel`：简写，端口默认为 25565

服务端对外固定使用虚拟端口 25565，并桥接到本机真实端口，所以服务端地址通常不用写端口。

## 命令

- `mcel net create <密码> [服务器名]`：创建网络（自动选择延迟最低的公共节点）
- `mcel net rename <服务器名>`：修改网络名
- `mcel node list` / `mcel node set <uri>`：查看或修改公共节点
- `mcel tstart [alias]` / `mcel tstop` / `mcel trestart`：开启、关闭、重启隧道
- `mcel rename <alias>`：修改服务器名 / 虚拟地址名
- `mcel auto start on|off`：自动启动开关
- `mcel server public`：切换公共网络模式
- `mcel status`：查看状态及节点检查
- `mcel peers`：查看对等节点
- `mcel version` / `mcel help（或mcel）`：版本信息与帮助

## 源码

Java 与 Kotlin 文件位于 `src/main/java`（`.kt` 文件同样按包目录放置）。随附源码归档标注使用 CFR 0.152 反编译。受反编译影响，部分 Kotlin 文件中出现占位类型名 `Pzqksx`（原为 `String`），这是归档本身的现象。

## 许可

本项目采用 MIT License。第三方组件、EasyTier 相关文件及内置的 WebAssembly 构建可能受各自许可约束，请一并遵守其许可条款。
