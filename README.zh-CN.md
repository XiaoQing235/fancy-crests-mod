<img src="src/main/resources/assets/fancycrests/icon.png" align="right" width="128px"/>

# Fancy Crests（Custom Names）

[![Minecraft](https://img.shields.io/badge/Minecraft-26.2-62B47A)](https://www.minecraft.net/)
[![Fabric](https://img.shields.io/badge/Loader-Fabric-DBB69D)](https://fabricmc.net/)
[![Java](https://img.shields.io/badge/Java-25-ED8B00)](https://adoptium.net/)
[![License](https://img.shields.io/badge/License-Apache--2.0-blue)](LICENSE)

简体中文 | [English](README.md)

这是一个面向服务端的 [Fabric](https://fabricmc.net/) 模组，客户端无需安装任何内容。它能为玩家提供丰富的自定义称号体验：支持限制数量并自由排序的前后缀、可自定义或从预设挑选的昵称，以及由管理员灵活配置的最多 2147483647 行头顶文本。

> [!CAUTION]
> 本项目在 **GPT-6-Astra**、**DeepSeek-V4.1-Flash-1017** 和 **GLM-5.3** 的协助下完成开发。
> 本模组最初面向作者自己的服务器需求设计，使用前请自行评估并承担风险。

## 功能

- **前缀和后缀**：每位玩家都可以同时装备多个称号，展示顺序与装备顺序一致；每个槽位的数量上限均可按需配置。
- **昵称系统**：支持校验昵称长度、允许字符和保留名称，也可以为特定玩家配置绕过校验的权限节点。
- **可配置的多行头顶文本**：文本可以与占位符和命名条件组合，每行单独设置可见性和刷新间隔。
- **显示名称模板**：支持调整 `prefixes`、`name`、`suffixes` 片段的排列顺序和分隔符。
- **专为原版客户端渲染**：可见的头顶行使用虚拟 `text_display` 实体，客户端虚拟队伍负责隐藏原版名称，不会更改服务端真实记分板队伍。
- **原生 GUI 菜单**：玩家可以直接在原版容器菜单中浏览、预览并装备称号，上手直观。
- **数据持久化**：底层使用带乐观版本控制的 SQLite 存储数据，服务器重启后玩家的选择依然完整保留。
- **配置热重载**：执行 `/fancycrests reload` 即可原子替换当前配置，并自动重新校验在线玩家的状态。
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
2. 将 `FancyCrests-<version>.jar` 放入 `mods/` 目录。
3. 首次启动服务器，等待生成默认配置文件 `config/FancyCrests/config.yaml`。
4. 按需编辑称号、模板和规则，然后执行 `/fancycrests reload` 使其生效。

## 命令

输入 `/fc` 打开玩家菜单，输入 `/fc help` 查看可用指令。原有 `/fancycrests`、`/names` 和 `/customnames` 仍接受原写法。新写法包括 `/fc prefix equip <ID>`、`/fc suffix clear`、`/fc nickname set <文本>` 和 `/fc admin player <玩家> menu`。

### 玩家命令

| 命令                            | 说明                                        |
| ------------------------------- | ------------------------------------------- |
| `menu`                          | 打开前缀、后缀和昵称菜单                    |
| `equip <prefix\|suffix> <id>`   | 装备自己有资格使用的称号                    |
| `unequip <prefix\|suffix> <id>` | 卸下一个称号                                |
| `unequip <prefix\|suffix> all`  | 卸下对应槽位的所有称号                      |
| `nickname <text>`               | 设置昵称（需要 `fancycrests.nickname.set`） |
| `nickname reset`                | 清除昵称并恢复显示档案名称                  |
| `nametag <on\|off>`             | 显示或隐藏允许本人查看的头顶文字            |

通过菜单顶栏切换前缀、后缀和昵称。称号列表只显示有资格使用的条目，已装备项置顶。在称号列表里，点击已装备的称号可以将其卸下，点击可用称号则会直接装备。进入昵称菜单后，玩家可以从管理员配置好的预设昵称中进行选择，或是重置昵称；如果想手动输入自定义昵称，则需要拥有 `fancycrests.nickname.set` 权限。需要注意，原版铁砧输入最多只支持 50 个字符（格式代码同样计入长度），如果配置允许更长的昵称，请改用昵称命令来输入。

### 管理员命令

| 命令                        | 说明                               |
| --------------------------- | ---------------------------------- |
| `grant <player> <titleId>`  | 添加本地称号所有权记录             |
| `revoke <player> <titleId>` | 撤销本地称号所有权记录             |
| `inspect <player>`          | 显示玩家状态、所有权和已装备称号   |
| `menu <player>`             | 在游戏内打开指定玩家的菜单并代为配置 |
| `preview <player>`          | 解析显示名称及各头顶行，但不修改状态 |
| `reload`                    | 原子重载配置                       |
| `validate`                  | 校验磁盘上的配置文件，但不应用配置 |
| `diagnose`                  | 查看通道、权限后端、目录和存储状态 |
| `nickname reset <player>`   | 重置指定玩家的昵称                 |

在游戏内使用 `/fancycrests admin menu [玩家]` 打开管理员菜单。可从列表选在线玩家，也可输入离线玩家的 UUID。菜单可发放或回收本地前缀和后缀、分配预设或自定义昵称、修改内置权限规则。还可进入目标的个人菜单编辑已装备称号和头顶显示。服务器配置入口在玩家选择页。

| 管理命令 | 操作 |
| --- | --- |
| `admin grant <玩家> <称号ID>` | 按 ID 发放前缀或后缀 |
| `admin revoke <玩家> <称号ID>` | 回收本地发放的称号 |
| `admin nickname set <玩家> <文本>` | 设置通过配置校验的昵称 |
| `admin nickname reset <玩家>` | 恢复玩家的真实名称 |
| `admin permission list <玩家>` | 查看玩家的内置显式规则 |
| `admin permission allow\|deny\|clear <玩家> <节点>` | 允许、拒绝或清除指定规则，支持 `.*` 后缀 |
| `admin config list` | 查看可编辑设置及当前值 |
| `admin config set <设置> <值>` | 保存并应用设置 |
| `admin config validate` / `admin config reload` | 校验或重载 YAML 配置 |

可编辑项包括四个通道开关、`nickname.allowSet`、`equipment.maxPrefixes`、`equipment.maxSuffixes` 和 `nametag.previewLines`。权限修改写入内置权限后端，最终判定仍遵循所有已启用权限后端的规则。

指定目标时可以使用 UUID，也可以使用精确匹配的在线玩家名称。需要注意，查找玩家时不会匹配昵称。

管理员可以在目标菜单中代为调整称号、昵称和目标玩家的本人头顶可见性。称号资格与昵称权限按目标玩家校验。目标离线时使用 UUID。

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

新安装会在 `config/FancyCrests/` 生成以下文件。

| 文件 | 内容 |
| --- | --- |
| `config.yaml` | 显示通道、模板、头顶行、装备上限与昵称规则 |
| `titles.yaml` | 以稳定 ID 为键的称号目录 |
| `permissions.yaml` | 按玩家 UUID 组织的本地 `permissions.nodes` 规则 |

已有的单文件配置可以继续使用。要切换布局，在 `config.yaml` 顶层加入 `layout: split`，把 `permissions` 整段移到 `permissions.yaml`。把 `titles` 移到 `titles.yaml`，使用原来的 `id` 作为条目键。原 `displayName`、`iconItem`、`sortOrder` 分别移到可选的 `menu.name`、`menu.icon`、`menu.order`。沿用原 ID 即可保留玩家的装备和发放记录。

```yaml
titles:
  veteran:
    slot: prefix
    text: "&6[老兵]"
    menu:
      name: 老兵
      icon: minecraft:gold_ingot
      order: 10
```

在主文件中，把 `displayTemplate` 移到 `display.nameTemplate`，通道开关改为 `display.<通道>.enabled`，对应的模板覆盖改为 `display.<通道>.template`。通道名是 `nametag`（原 `headRender`）、`chat`、`tabList` 和 `placeholders`（原 `placeholdersExport`）。空目录写成 `titles: {}`，空权限写成 `permissions: {nodes: {}}`。用 `/fc admin config validate` 校验，成功后用 `/fc admin config reload` 一次应用三份文件。

## 配置参考

加载 `config/FancyCrests/config.yaml` 时会严格校验并报告问题的具体配置路径，未知或拼写错误的字段均视为错误。重载失败时保留当前配置；启动加载失败时使用最近一次有效副本 `config.yaml.last-good`；两者均不可用时进入保护模式，避免更改玩家已保存的称号。修复配置后重启或执行 `/fancycrests reload`。

| 配置区段            | 用途                                                         |
| ------------------- | ------------------------------------------------------------ |
| `channels`          | 独立开关：`headRender`、`chat`、`tabList`、`placeholdersExport`；可选的 `headRenderTemplate` / `chatTemplate` / `tabListTemplate` 可为各通道覆盖全局显示名称模板（未设置表示继承全局模板；`[]` 表示该通道的名称为空） |
| `equipment`         | 每位玩家的 `maxPrefixes` / `maxSuffixes` 上限（0–10；`0` 会禁用对应槽位） |
| `nickname`          | `maxLength` / `minLength`（1–64）、`pattern`、`reservedNames`、`allowSet` |
| `permissions.nodes` | 内置后端：按 UUID 设置 `allow` / `deny` 列表（支持以 `.*` 结尾的通配符） |
| `displayTemplate` | 按顺序排列的片段，类型为 `prefixes` / `name` / `suffixes`；每段可设 `separator` 和可选的 `separatorStyle` |
| `conditions`        | 可在文本模板中通过 `%condition:name%` 引用的命名条件 |
| `nametag.lines`     | 从上到下排列的头顶文字，最多 2147483647 行；每行单独配置 |
| `render`            | `distanceBlocks`（8–128）、底部行的 `offset` 和非负的 `lineSpacing` |
| `titles`            | `id`、`slot`（`prefix`/`suffix`）、`displayName`、`text`（`&` 颜色代码）、`permission`、`category`、`iconItem`、`sortOrder`（0–10000） |

你可以在 `nickname` 区段中添加 `presets` 列表，按菜单中希望展示的顺序列出可选昵称，例如：`presets: ["&aExplorer", "&bBuilder"]`。拥有 `fancycrests.menu` 权限的玩家即使没有自定义昵称权限，也能在菜单里直接选择预设或重置昵称。不过预设依然需要通过昵称长度、格式、保留名称和玩家重名检查；如果将 `allowSet` 设为 `false`，则会同时禁用预设选择和自定义输入，但依然允许玩家重置昵称。

称号在菜单中默认使用命名牌图标。如果想更换图标，只需把 `iconItem` 设为已注册的物品 ID（例如 `minecraft:diamond`）。已装备的称号在菜单中会带有附魔光效，未装备的则没有，方便玩家一眼区分。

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

头顶行中的 `%fancycrests:display%` 是按显示名称模板拼好的完整内容。`seeThrough` 和 `selfVisible` 默认为 `false`，`refreshTicks` 默认为 20。玩家自己的显示开关默认开启，并会跨重启保存；可使用菜单中的末影之眼或 `/fancycrests nametag on|off` 切换。只有个人开关和该行 `selfVisible` 同时开启，本人才能看见该行。不配置 `nametag` 时使用默认显示名称行；`lines: []` 则不显示头顶行。`render.offset` 设置底部行相对于玩家的位置，`render.lineSpacing` 设置相邻行间距。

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
