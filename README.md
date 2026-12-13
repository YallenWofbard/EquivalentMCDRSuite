# Equivalent MCDR Suite

MCDR 插件功能移植到 Fabric：多槽位备份/定时回档、入服提示、坐标查询。**纯服务端安装，客户端无需安装**。适用于 Minecraft 26.2。

## 为什么做这个

雨云等 MCSM 面板服不提供 Shell 权限，也无法安装 Python，因此无法运行 MCDR 本体——MCDR 生态里那些好用的插件也就用不上了。

本项目换了个思路：不改服务器环境，直接把想要的 MCDR 插件功能用 Fabric mod 重写。

## 做了什么

把三个常用 MCDR 插件的功能重新实现，指令保持 MCDR 习惯：

| MCDR 原插件 | 本 mod 对应功能 |
|---|---|
| QuickBackupM + TQB (TimedQBM) | 多槽位备份 / 回档 / 定时备份 |
| JoinMOTD | 玩家入服欢迎信息 |
| WhereIs | 玩家坐标查询与广播 |

## 怎么用

只装在服务端 `mods/` 目录即可，玩家用原版客户端连接，无需安装任何东西。

环境要求：Minecraft 26.2 + Fabric Loader 0.20.1 + Java 25 + Fabric API（服务端装即可，玩家无需安装）。

> 兼容性：本 mod 用 Fabric API 0.161.1 编译，但只用了命令注册、事件、文本组件等基础 API，0.158.0 及更高版本可直接使用，无需升级 Fabric API。

源码为完整 Gradle 工程，clone 后执行 `gradle build` 即可重新编译出 jar。

---

## 安装

1. 把编译出的 `mcdrtools-1.0.0.jar` 放进服务器的 `mods/` 文件夹。
2. 重启服务器。首次启动会在 `config/mcdrtools.json` 生成配置文件。
3. 编辑配置文件（改完在游戏内用 `/qb reload` 或 `/motd reload` 重载）。

---

## 指令清单

### 备份（需 OP / 管理员权限）
| 指令 | 说明 |
|---|---|
| `/qb` | 帮助 |
| `/qb make [注释]` | 创建备份到槽位 1，旧备份顺延 |
| `/qb list` | 列出所有槽位 |
| `/qb back [槽位]` | 请求回档（默认槽位 1） |
| `/qb confirm` | 确认回档（会覆盖当前存档并重启服务器） |
| `/qb abort` | 取消回档 |
| `/qb del <槽位>` | 删除指定槽位 |
| `/qb reload` | 重载配置 |

### 定时备份（TQB）
| 指令 | 说明 |
|---|---|
| `/tqb enable` | 开启定时备份 |
| `/tqb disable` | 关闭定时备份 |
| `/tqb status` | 查看状态与距下次备份时间 |
| `/tqb reset` | 重置计时器 |

### 入服提示
| 指令 | 说明 |
|---|---|
| `/motd` | 查看当前欢迎信息 |
| `/motd reload` | 重载配置（管理员） |

### 坐标查询
| 指令 | 说明 |
|---|---|
| `/whereis <玩家>` | 查询某玩家坐标（默认仅管理员可用，广播时目标玩家发光高亮） |
| `/here` | 广播自己的坐标，并让自己发光高亮（原版 glowing 效果，客户端无需安装） |

---

## 配置文件 `config/mcdrtools.json`

### backup（备份）
- `enabled`: 备份功能总开关
- `slots`: 槽位数量（默认 5）
- `scheduledBackup`: 定时备份开关（默认 true）
- `intervalMinutes`: 定时备份间隔分钟（默认 30）
- `requireOnlinePlayers`: 无玩家在线时不自动备份（默认 false）
- `ignoredFiles`: 备份时忽略的文件（如 session.lock）
- `notifyPlayers`: 备份时向全员广播（默认 true）
- `restoreCountdownSeconds`: 预留字段

### motd（入服提示）
- `enabled`: 开关
- `lines`: 欢迎信息多行文本，支持 `&` 颜色码、`%player%`、`%days%`
- `startDate`: 开服日期 `yyyy-MM-dd`，用于计算 `%days%`
- `rejoinCooldownMinutes`: 重进冷却（0 = 每次都发）

### whereis（坐标）
- `enabled`: 开关
- `allowPublicQuery`: 是否允许普通玩家查询他人坐标（默认 false）
- `broadcastOnQuery`: 查询时广播给全员（默认 true）
- `highlightSeconds`: 高亮（发光轮廓）持续秒数（默认 5，0 = 关闭）

---

## 与 MCDR 原版的差异说明

1. **回档重启方式**：MCDR 版会优雅地停服再回档；本 mod 在替换存档后以退出码 1 退出，依赖 MCSM 面板的"自动重启"把服务器拉起。**请确认面板的自动重启已开启**。
2. **差异备份**：本 mod 采用完整复制（忽略 session.lock 等），未实现 hash 差异备份，可靠性优先。
3. **指令前缀**：MCDR 用 `!!qb`，本 mod 用 `/qb`（Fabric 原生）。
4. **权限**：使用 Fabric 的 op 权限等级（COMMANDS_MODERATOR），对应 MCDR 的 helper 等级。
5. **WhereIs 高亮**：广播坐标文本 + 主世界/下界换算，并给目标玩家施加原版 `glowing` 发光轮廓效果（客户端零安装）。配置项 `whereis.highlightSeconds` 控制高亮秒数，默认 5 秒，设为 0 关闭。

---

## 构建

需要 Java 25。在项目根目录执行：

```bash
gradle build
```

产物位于 `build/libs/mcdrtools-1.0.0.jar`。

## 许可证

MIT
