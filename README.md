<img src="src/main/resources/assets/fancycrests/icon.png" align="right" width="128px"/>

# Fancy Crests (Custom Names)

[![Minecraft](https://img.shields.io/badge/Minecraft-26.2-62B47A)](https://www.minecraft.net/)
[![Fabric](https://img.shields.io/badge/Loader-Fabric-DBB69D)](https://fabricmc.net/)
[![Java](https://img.shields.io/badge/Java-25-ED8B00)](https://adoptium.net/)
[![License](https://img.shields.io/badge/License-Apache--2.0-blue)](LICENSE)

[简体中文](README.zh-CN.md) | English | [Download](https://github.com/XiaoQing235/fancy-crests-mod/releases/latest)

This is a server-side [Fabric](https://fabricmc.net/) mod that gives players a rich customizable title experience without requiring anything on the client. Players can equip prefixes and suffixes, choose or set a nickname, and preview their appearance in the game. Server owners control display formats, title eligibility and nickname rules.

> [!CAUTION]
> Developed with assistance from **GPT-6-Astra**, **DeepSeek-V4.1-Flash-1017** and **GLM-5.3**.
> The mod was originally designed for the author's own server. Please evaluate it for yourself and use it at your own risk.

## Features

- **Prefixes and suffixes**: Each player can equip multiple titles at once. They appear in the order equipped, and the limit for each slot can be configured.
- **Nickname system**: Validates nickname length, allowed characters and reserved names. Permission nodes can be configured to bypass validation for specific players.
- **Configurable nametag lines**: Combine text, placeholders and named conditions, and set visibility and refresh intervals for each line.
- **Display-name templates**: Arrange the `prefixes`, `name` and `suffixes` segments and configure their separators.
- **Rendered for vanilla clients**: Visible nametag lines use virtual `text_display` entities. A client-side virtual team hides the vanilla name without changing real server scoreboard teams.
- **Player and administrator menus**: Browse eligible titles in catalog order, preview the result, or manage grants, nicknames, permissions and server settings. Menus and player feedback are available in English and Simplified Chinese.
- **Data persistence**: Uses SQLite with optimistic revision control. Player choices are retained across server restarts.
- **Configuration hot reload**: Run `/fc admin config reload` to atomically replace the active configuration and revalidate online players.
- **Built-in permission backend**: Works out of the box without an additional permissions plugin. If LuckPerms is installed, its permission backend can also be used.

## Requirements

| Component | Version |
| --- | --- |
| Minecraft | 26.2 |
| Fabric Loader | 0.20.1+ |
| Fabric API | 0.161.0+26.2 |
| Fabric Language Kotlin | 1.14.2+kotlin.2.4.21 |
| Java | 25 |

Optional integrations: **LuckPerms** (Fabric) 5.5.85 and **Text Placeholder API** 3.1.0-beta.1+26.2.

Nothing needs to be installed on the client.

## Installation

1. Install Fabric Loader, Fabric API and Fabric Language Kotlin on the server.
2. Download the mod JAR from [GitHub Releases](https://github.com/XiaoQing235/fancy-crests-mod/releases/latest) and put it in the server's `mods/` directory.
3. Start the server to generate `config.yaml`, `titles.yaml` and `permissions.yaml` under `config/FancyCrests/`. Add titles to `titles.yaml`.
4. Run `/fc admin config validate`, then `/fc admin config reload`. Join with a vanilla client and run `/fc` to open the player menu.

## Language

Menus and gameplay feedback use Simplified Chinese when the player selects `zh_cn` in Minecraft. English is used for the console and other client languages. Titles and nickname presets use the text configured by the server.

## Commands

The four command roots are interchangeable aliases. Examples use `/fc`, and the same syntax works with `/fancycrests`, `/names`, and `/customnames`.

### Player Commands

| Command | Action |
| --- | --- |
| `/fc` or `/fc menu` | Open your title menu |
| `/fc help` | Show commands available to you |
| `/fc <prefix\|suffix> equip <id>` | Equip an available title |
| `/fc <prefix\|suffix> unequip <id>` | Remove an equipped title |
| `/fc <prefix\|suffix> clear` | Clear the selected slot |
| `/fc nickname set <text>` / `/fc nickname reset` | Set or reset your nickname |
| `/fc nametag <show\|hide>` | Toggle your own overhead visibility |

Use the top row to switch between prefixes, suffixes and nicknames. The title list shows titles you are eligible to use in the order declared in `titles.yaml`. In the title list, click an equipped title to unequip it, or an available title to equip it. In the nickname menu, players can choose an administrator-configured preset or reset their nickname. Manually entering a custom nickname requires the `fancycrests.nickname.set` permission. Note that the vanilla anvil input supports at most 50 characters, including formatting codes. If the configuration allows longer nicknames, use the nickname command instead.

### Administrator Commands

| Command | Action |
| --- | --- |
| `/fc admin menu` | Open the administrator home |
| `/fc admin player <player> menu` | Open the player management screen |
| `/fc admin player <player> <inspect\|preview>` | Check player state or the rendered display |
| `/fc admin player <player> <grant\|revoke> <id>` | Manage a local title grant |
| `/fc admin nickname set <player> <text>` / `/fc admin nickname reset <player>` | Manage a player's nickname |
| `/fc admin permission list <player>` | View local permission rules |
| `/fc admin permission <allow\|deny\|clear> <player> <node>` | Change a local permission rule |
| `/fc admin config list` / `/fc admin config set <setting> <value>` | View or edit settings |
| `/fc admin config <validate\|reload>` | Check or apply all three YAML files |
| `/fc admin diagnose` | Check channel, permissions, catalog and storage state |

Targets are exact online player names or UUIDs. The administrator menu can select an online player or look up a UUID. Menus can be opened in game.

## Permissions

| Node | Default |
| --- | --- |
| `fancycrests.menu` | Everyone |
| `fancycrests.equip` | Everyone |
| `fancycrests.nickname.set` | Operators; other players need an explicit grant |
| `fancycrests.nickname.bypass_reserved` | Operators; other players need an explicit grant |
| `fancycrests.admin.grant` | Operators |
| `fancycrests.admin.revoke` | Operators |
| `fancycrests.admin.inspect` | Operators |
| `fancycrests.admin.menu` | Operators |
| `fancycrests.admin.preview` | Operators |
| `fancycrests.admin.reload` | Operators |
| `fancycrests.admin.validate` | Operators |
| `fancycrests.admin.diagnose` | Operators |
| `fancycrests.admin.nickname_reset` | Operators |
| `fancycrests.admin.nickname_set` | Operators |
| `fancycrests.admin.permissions` | Operators, including delegation of administrator nodes |
| `fancycrests.admin.config` | Operators |

By default, operators also have the custom permission nodes used by title definitions and named conditions within Fancy Crests. These permissions only apply within the mod; they are not written to LuckPerms or granted to other mods. A player's operator status is determined by the vanilla operator list, including lower-level operators and eligible singleplayer world owners.

Each node is evaluated in this order: explicit deny → explicit allow → operator access to mod nodes → the default listed above. A deny from any backend takes precedence over an allow or operator status. You can use the built-in `permissions.nodes` deny list or set a node to `false` in LuckPerms to disable a specific node for an operator. If an operator's external permission data is still loading, the system waits until it has loaded and any deny rules can be checked before granting access. When an online player's operator status changes, the mod revalidates their equipped titles and display state.

The nickname bypass node skips reserved-name checks and checks for conflicts with other online players' real names. Disabling the nickname permission does not remove an existing nickname. Similarly, because local title ownership is an independent eligibility source, denying a title's permission node does not revoke existing ownership. The console and RCON can run administrator commands but cannot run player-only commands.

## Split configuration

Fresh installations generate `config.yaml`, `titles.yaml`, and `permissions.yaml` in `config/FancyCrests/`. The main file requires `layout: split` and `display.nameTemplate`. Set `display.<channel>.enabled` and optionally `display.<channel>.template` for `nametag`, `chat`, and `tabList`. The `placeholders` channel has an `enabled` switch. Omitting a channel template inherits the shared format.

SQLite schema 2 is required. Older databases, single-file configurations and older recovery copies are rejected. A new database starts with empty player equipment, nicknames, grants, and display preferences.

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

Use `/fc admin config validate` to check all three files and `/fc admin config reload` to apply them. If validation fails, the active configuration stays in effect. On startup, a valid three-file snapshot in `config.yaml.last-good` can be loaded if the active files fail validation.

You can add a `presets` list to the `nickname` section to list selectable nicknames in the order they should appear in the menu, for example: `presets: ["&aExplorer", "&bBuilder"]`. Players with `fancycrests.menu` can choose a preset or reset their nickname from the menu even without the custom nickname permission. Presets still undergo nickname length, pattern, reserved-name and player-name checks. Setting `allowSet` to `false` disables both preset selection and custom input, but still allows players to reset their nickname.

Titles use a name tag icon in the menu by default. To change it, set `menu.icon` to a registered item ID, such as `minecraft:diamond`. Equipped titles have an enchantment glint in the menu, while unequipped ones do not, making them easy to distinguish.

Numeric fields are checked strictly: `3.0` is accepted as the integer `3`, while `3.9`, `1e5` and values outside the allowed range produce an error with the exact path. Nicknames also cannot begin or end with whitespace.

Titles with a `permission` can only be equipped by players who own them locally or are allowed to use the corresponding node by the active permission backend.

Configure head text in `nametag.lines`. Each line has its own template, visibility through blocks, refresh period in server ticks and permission to be seen by its owner:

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

`%fancycrests:display%` in a nametag line is the assembled display-name template. `seeThrough` and `selfVisible` default to `false`; `refreshTicks` defaults to 20. Each player's own-visibility preference defaults to on and is saved across restarts. Use the eye in the menu or `/fc nametag show|hide` to change it. A player sees their own line only when both their preference and that line's `selfVisible` are enabled. Omitting `nametag` uses the default display-name line; `lines: []` shows no nametag lines. `render.offset` positions the bottom line relative to the player and `render.lineSpacing` sets the distance between adjacent lines.

Hover over the player head at the center of the menu's top row to preview the configured lines in order. `nametag.previewLines` defaults to 10 and accepts 0–256. A value of 0 hides the preview. The eye at the far left toggles own nametag visibility.

## Text Formatting

Title text, nickname input, `separatorStyle` and static template text all support classic color codes. Use the `&` prefix (for example, `&6Gold`, `&lbold`, and `&r` to reset formatting), which is convenient in chat and configuration files. Existing configurations can continue to use the vanilla `§` prefix. Doubling the prefix as `&&` escapes it to a literal `&`, so `R&&D` displays as written. Unrecognized combinations such as `Tom & Jerry` are also preserved as-is.

## Placeholders

Templates can use `%player%`, `%player:dimension%` (for example `minecraft:overworld`), the placeholders below, named conditions, and placeholders registered by other mods through Fabric Text Placeholder API:

| Placeholder | Value |
| --- | --- |
| `%fancycrests:prefix%` | Equipped prefixes joined with the configured separator; empty when there are none |
| `%fancycrests:suffix%` | Equipped suffixes joined with the configured separator; empty when there are none |
| `%fancycrests:nickname%` | Nickname, or the current profile name if unset |

Define reusable conditional placeholders in the YAML file:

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

Use `%condition:nickname%` in a template. `type` defaults to `AND` and can also be `OR`. Comparisons support `=`, `==`, `!=`, `<`, `<=`, `>` and `>=`; ordering comparisons require numbers. References to missing or cyclic conditions are configuration errors. Missing external placeholders remain visible as written and do not produce a successful comparison.

## Integrations

- **LuckPerms**: When Fabric LuckPerms is detected, the mod registers the `luckperms` backend after the built-in backend. Explicit allow or deny rules take precedence; undefined nodes fall back to the defaults described above. Permission changes are rechecked on the main thread so titles that are no longer allowed are removed promptly.
- **Text Placeholder API**: When installed, templates can read registered provider placeholders such as `%player:displayname%`, `%player:statistic_raw used netherite_hoe%`, or TAB's Fabric exports. When TAB's Fabric expansion is enabled, unresolved tokens are also checked through its placeholder registry. Each provider and its compatible version must actually be installed. Bukkit-only Essentials/PlaceholderAPI expansions are not available on a Fabric server unless an appropriate bridge supplies them. The four Fancy Crests placeholders can also be exported to other mods when `channels.placeholdersExport` is enabled.
- **LuckPerms placeholders**: With Fabric LuckPerms installed, `%luckperms:prefix%`, `%luckperms:suffix%`, `%luckperms:primary_group_name%` and `%luckperms:meta key%` work directly; other tokens require a compatible provider.

## License

[Apache-2.0](LICENSE)
