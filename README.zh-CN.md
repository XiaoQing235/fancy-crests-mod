<img src="src/main/resources/assets/fancycrests/icon.png" align="right" width="128px"/>

# Fancy Crests（Custom Names）

[![Minecraft](https://img.shields.io/badge/Minecraft-26.2-62B47A)](https://www.minecraft.net/)
[![Fabric](https://img.shields.io/badge/Loader-Fabric-DBB69D)](https://fabricmc.net/)
[![Java](https://img.shields.io/badge/Java-25-ED8B00)](https://adoptium.net/)
[![License](https://img.shields.io/badge/License-Apache--2.0-blue)](LICENSE)

简体中文 | [English](README.md) | [下载](https://github.com/XiaoQing235/fancy-crests-mod/releases/latest)

这是一个面向服务端的 [Fabric](https://fabricmc.net/) 模组，客户端无需安装任何内容。玩家可以装备前缀和后缀、设置或选择昵称，并在游戏里预览装扮。服主可以配置显示格式、称号资格和昵称规则。

> [!CAUTION]
> 本项目在 **GPT-6-Astra**、**DeepSeek-V4.1-Flash-1017** 和 **GLM-5.3** 的协助下完成开发。
> 本模组最初面向作者自己的服务器需求设计，使用前请自行评估并承担风险。

## 功能

- **前缀和后缀**：每位玩家都可以同时装备多个称号，展示顺序与装备顺序一致；每个槽位的数量上限均可按需配置。
- **昵称系统**：支持校验昵称长度、允许字符和保留名称，也可以为特定玩家配置绕过校验的权限节点。
- **可配置的多行头顶文本**：文本可以与占位符和命名条件组合，每行单独设置可见性和刷新间隔。
- **显示名称模板**：支持调整 `prefixes`、`name`、`suffixes` 片段的排列顺序和分隔符。
- **专为原版客户端渲染**：可见的头顶行使用虚拟 `text_display` 实体，客户端虚拟队伍负责隐藏原版名称，不会更改服务端真实记分板队伍。
- **玩家和管理菜单**：玩家按目录顺序浏览有资格使用的称号并预览装扮。管理员可以发放称号、调整昵称、编辑权限与服务器设置。菜单和玩家反馈支持简体中文和英文。
- **数据持久化**：底层使用带乐观版本控制的 SQLite 存储数据，服务器重启后玩家的选择依然完整保留。
- **配置热重载**：执行 `/fc admin config reload` 即可原子替换当前配置，并自动重新校验在线玩家的状态。
- **内置权限后端**：无需额外安装权限插件即可开箱即用；如果服务器装有 LuckPerms，也可以直接选用其权限后端。

## 环境要求

| 组件                   | 版本                 |
| ---------------------- | -------------------- |
| Minecraft              | 26.2                 |
| Fabric Loader          | 0.20.1+              |
| Fabric API             | 0.161.0+26.2         |
| Fabric Language Kotlin | 1.14.2+kotlin.2.4.21 |
| Java                   | 25                   |

可选：**LuckPerms**（Fabric）5.5.85、**Text Placeholder API** 3.1.0-beta.1+26.2。

客户端无需安装任何内容。

## 安装

1. 在服务端安装 Fabric Loader、Fabric API 和 Fabric Language Kotlin。
2. 从 [GitHub Releases](https://github.com/XiaoQing235/fancy-crests-mod/releases/latest) 下载模组 JAR，放入服务端的 `mods/` 目录。
3. 启动服务端，在 `config/FancyCrests/` 生成 `config.yaml`、`titles.yaml`、`permissions.yaml`。在 `titles.yaml` 中添加称号。
4. 先执行 `/fc admin config validate`，再用 `/fc admin config reload` 应用配置。使用原版客户端进服后，输入 `/fc` 打开玩家菜单。

## 语言

菜单和游戏操作反馈随玩家的 Minecraft 语言切换。客户端选择简体中文（`zh_cn`）时使用简体中文，其他语言和服务器控制台使用英文。称号和预设昵称使用服主填写的文本。

## 命令

四个命令根的语法和行为完全相同，可互换使用。`/fc`、`/fancycrests`、`/names`、`/customnames`。以下示例使用 `/fc`。

### 玩家命令

| 命令 | 操作 |
| --- | --- |
| `/fc` 或 `/fc menu` | 打开自己的称号菜单 |
| `/fc help` | 查看可用命令 |
| `/fc <prefix\|suffix> equip <ID>` | 装备一个有资格使用的称号 |
| `/fc <prefix\|suffix> unequip <ID>` | 卸下已装备的称号 |
| `/fc <prefix\|suffix> clear` | 清空对应槽位 |
| `/fc nickname set <文本>` / `/fc nickname reset` | 设置或恢复昵称 |
| `/fc nametag <show\|hide>` | 切换本人头顶文字显示 |

通过菜单顶栏切换前缀、后缀和昵称。称号列表只显示有资格使用的条目，按 `titles.yaml` 中的声明顺序排列。在称号列表里，点击已装备的称号可以将其卸下，点击可用称号则会直接装备。进入昵称菜单后，玩家可以从管理员配置好的预设昵称中进行选择，或是重置昵称；如果想手动输入自定义昵称，则需要拥有 `fancycrests.nickname.set` 权限。需要注意，原版铁砧输入最多只支持 50 个字符（格式代码同样计入长度），如果配置允许更长的昵称，请改用昵称命令来输入。

### 管理员命令

| 命令 | 操作 |
| --- | --- |
| `/fc admin menu` | 打开管理员首页 |
| `/fc admin player <玩家> menu` | 打开指定玩家的管理菜单 |
| `/fc admin player <玩家> <inspect\|preview>` | 查看玩家状态或显示效果 |
| `/fc admin player <玩家> <grant\|revoke> <ID>` | 发放或回收本地称号 |
| `/fc admin nickname set <玩家> <文本>` / `/fc admin nickname reset <玩家>` | 管理指定玩家的昵称 |
| `/fc admin permission list <玩家>` | 查看本地权限规则 |
| `/fc admin permission <allow\|deny\|clear> <玩家> <节点>` | 编辑本地权限规则 |
| `/fc admin config list` / `/fc admin config set <设置> <值>` | 查看或编辑服务器设置 |
| `/fc admin config <validate\|reload>` | 校验或应用三份 YAML |
| `/fc admin diagnose` | 查看通道、权限、目录和存储状态 |

目标使用在线玩家的准确名称或 UUID。管理员菜单可选在线玩家，也可按 UUID 查找。打开菜单需要在游戏内执行命令。

## 权限

| 节点                                   | 默认权限                   |
| -------------------------------------- | -------------------------- |
| `fancycrests.menu`                     | 所有人                     |
| `fancycrests.equip`                    | 所有人                     |
| `fancycrests.nickname.set`             | 管理员；其他玩家需明确授权 |
| `fancycrests.nickname.bypass_reserved` | 管理员；其他玩家需明确授权 |
| `fancycrests.admin.grant`              | 管理员                     |
| `fancycrests.admin.revoke`             | 管理员                     |
| `fancycrests.admin.inspect`            | 管理员                     |
| `fancycrests.admin.menu`               | 管理员                     |
| `fancycrests.admin.preview`            | 管理员                     |
| `fancycrests.admin.reload`             | 管理员                     |
| `fancycrests.admin.validate`           | 管理员                     |
| `fancycrests.admin.diagnose`           | 管理员                     |
| `fancycrests.admin.nickname_reset`     | 管理员                     |
| `fancycrests.admin.nickname_set`       | 管理员                     |
| `fancycrests.admin.permissions`        | 管理员，可委派管理节点     |
| `fancycrests.admin.config`             | 管理员                     |

在 Fancy Crests 中，管理员默认还拥有称号定义和命名条件中所使用的自定义权限节点。不过这些权限仅在模组内部生效，不会写入 LuckPerms，也不会授予其他模组。玩家的管理员身份由原版管理员列表决定，包括较低等级的管理员以及符合条件的单人游戏存档房主。

每个权限节点的判定顺序依次为：明确拒绝 → 明确允许 → 管理员对模组节点的访问权 → 上表规定的默认值。无论来自哪个后端，拒绝规则的优先级都高于允许或管理员身份。因此，你可以通过内置 `permissions.nodes` 的拒绝列表，或在 LuckPerms 中将节点设为 `false`，来单独禁用某位管理员的特定节点。如果管理员的外部权限数据仍在加载中，系统会等待数据加载完成并确认没有拒绝规则后，再授予其访问权。在线玩家的管理员身份发生变化后，模组会自动重新校验其已装备的称号与显示状态。

拥有昵称绕过节点后，设置昵称时会跳过保留名称检查，以及与其他在线玩家真实名称冲突的检查。禁用昵称权限并不会删除玩家已有的昵称；同样地，由于称号的本地所有权记录是独立的资格来源，拒绝某个称号的权限节点也不会撤销已有所有权。另外，控制台和 RCON 可以执行管理员命令，但无法执行仅限玩家使用的命令。

## 三文件配置

全新安装会在 `config/FancyCrests/` 生成 `config.yaml`、`titles.yaml`、`permissions.yaml`。主文件需要 `layout: split` 和 `display.nameTemplate`。用 `display.<通道>.enabled` 设置通道开关。通道名为 `nametag`、`chat`、`tabList` 和 `placeholders`。前三个通道可通过 `display.<通道>.template` 覆盖全局格式。

数据库要求 SQLite schema 2。旧数据库、旧单文件配置和旧恢复副本会被拒绝。新库的装备、昵称、称号发放记录和显示偏好从空状态开始。

**titles.yaml**

```yaml
titles:
  veteran:
    slot: prefix
    text: "&6[Veteran]"
    menu:
      name: Veteran
      icon: minecraft:gold_ingot
```

**permissions.yaml**

```yaml
permissions:
  nodes: {}
```

用 `/fc admin config validate` 校验全部文件，用 `/fc admin config reload` 一次应用。校验失败时保留当前生效配置。启动时如果三份文件无法通过校验，会尝试读取 `config.yaml.last-good` 中的有效三文件快照。

你可以在 `nickname` 区段中添加 `presets` 列表，按菜单中希望展示的顺序列出可选昵称，例如：`presets: ["&aExplorer", "&bBuilder"]`。拥有 `fancycrests.menu` 权限的玩家即使没有自定义昵称权限，也能在菜单里直接选择预设或重置昵称。不过预设依然需要通过昵称长度、格式、保留名称和玩家重名检查；如果将 `allowSet` 设为 `false`，则会同时禁用预设选择和自定义输入，但依然允许玩家重置昵称。

称号在菜单中默认使用命名牌图标。如果想更换图标，只需把 `menu.icon` 设为已注册的物品 ID（例如 `minecraft:diamond`）。已装备的称号在菜单中会带有附魔光效，未装备的则没有，方便玩家一眼区分。

所有数值字段都会进行严格校验：`3.0` 会作为整数 `3` 正常接受，而 `3.9`、`1e5` 以及超出字段允许范围的值都会直接报错，并指出精确路径。昵称的首尾不能包含空白字符。

带有 `permission` 的称号，仅能由在本地拥有该称号，或被当前权限后端允许使用对应节点的玩家装备。

通过 `nametag.lines` 配置头顶显示。每行可以分别设置文本、是否穿墙、刷新间隔（服务器 tick）以及是否允许玩家本人看见：

```yaml
nametag:
  previewLines: 10
  lines:
    - content: "%fancycrests:display%"
      seeThrough: false
      refreshTicks: 20
      selfVisible: true
    - content: "%condition:example%"
      seeThrough: true
      refreshTicks: 40
      selfVisible: false
```

头顶行中的 `%fancycrests:display%` 是按显示名称模板拼好的完整内容。`seeThrough` 和 `selfVisible` 默认为 `false`，`refreshTicks` 默认为 20。玩家自己的显示开关默认开启，并会跨重启保存；可使用菜单中的末影之眼或 `/fc nametag show|hide` 切换。只有个人开关和该行 `selfVisible` 同时开启，本人才能看见该行。不配置 `nametag` 时使用默认显示名称行；`lines: []` 则不显示头顶行。`render.offset` 设置底部行相对于玩家的位置，`render.lineSpacing` 设置相邻行间距。

将鼠标悬停在菜单顶行正中的玩家头颅上，可按顺序预览已配置的头顶行。`nametag.previewLines` 默认为 10，取值范围为 0–256，设为 0 时隐藏预览。顶行最左侧的末影之眼控制本人可见性。

## 文本格式

称号文本、昵称输入、`separatorStyle` 和模板中的静态文本均支持经典颜色代码。你可以直接使用 `&` 前缀（例如 `&6Gold`、`&lbold`，`&r` 用于重置格式），在聊天框和配置文件里输入都很方便；现有配置继续使用原版 `§` 前缀也同样支持。双写前缀 `&&` 可转义为字面量 `&`，因此使用 `R&&D` 即可原样显示出字面内容；而像 `Tom & Jerry` 这样无法识别的组合，也会直接保留原文。

## 占位符

模板支持 `%player%`、`%player:dimension%`（例如 `minecraft:overworld`）、下列占位符、命名条件，以及其他模组通过 Fabric Text Placeholder API 注册的占位符：

| 占位符                    | 值                                           |
| ------------------------- | -------------------------------------------- |
| `%fancycrests:prefix%`    | 已装备前缀按配置的分隔符连接；没有前缀时为空 |
| `%fancycrests:suffix%`    | 已装备后缀按配置的分隔符连接；没有后缀时为空 |
| `%fancycrests:nickname%`  | 昵称；未设置时为当前档案名称                 |

可以在 YAML 中定义可复用的条件占位符：

```yaml
conditions:
  nickname:
    conditions:
      - "%player%=%player:displayname%"
    true: "%player%"
    false: "~%player:displayname%"
  example:
    conditions: ["%player%=TestPlayer", "permission:example.staff"]
    type: AND
    true: "&bStaff %condition:nickname%"
    false: ""
```

模板中使用 `%condition:nickname%`。`type` 默认 `AND`，也可设为 `OR`；比较支持 `=`、`==`、`!=`、`<`、`<=`、`>`、`>=`，大小比较要求数字。条件引用不存在或存在循环时会报配置错误；外部占位符不可用时保留原文，比较不会误判为成功。

## 集成

- **LuckPerms**：检测到 Fabric 版 LuckPerms 时，模组会在内置后端之后注册 `luckperms` 后端。明确的允许或拒绝规则会优先生效，未定义的节点则会回退到上文规定的默认值。当权限发生变更时，系统会在主线程重新进行检查，确保被撤销资格的称号能够及时移除。
- **Text Placeholder API**：安装后可读取其他提供者注册的占位符，例如 `%player:displayname%`、`%player:statistic_raw used netherite_hoe%` 或 TAB 的 Fabric 导出。启用 TAB 的 Fabric 扩展后，未解析的占位符还会通过 TAB 的注册表查询。需要实际安装兼容当前版本的提供者。仅支持 Bukkit 的 Essentials/PlaceholderAPI 扩展不能在 Fabric 服务端直接使用，除非有合适的桥接模组提供。开启 `channels.placeholdersExport` 后也可向其他模组导出上述四个 Fancy Crests 占位符。
- **LuckPerms 占位符**：安装 Fabric LuckPerms 后可直接使用 `%luckperms:prefix%`、`%luckperms:suffix%`、`%luckperms:primary_group_name%` 和 `%luckperms:meta key%`；其他占位符需要相应兼容提供者。

## 许可证

[Apache-2.0](LICENSE)
