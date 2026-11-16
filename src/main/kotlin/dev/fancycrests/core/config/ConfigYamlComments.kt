package dev.fancycrests.core.config

/** Adds administrator-facing guidance without changing configuration values. */
internal object ConfigYamlComments {
    private val introduction = """
        # Fancy Crests 配置 / Configuration
        # 修改后执行 /fancycrests reload；可先用 /fancycrests validate 检查。
        # After editing, use /fancycrests validate and /fancycrests reload.
        # 含 & 色码或 % 占位符的文本请加引号，例如 "&aVIP"、"%player%"。
        # Quote text containing colour codes or placeholders, such as "&aVIP".
        # 时间使用服务器 tick；正常速度下 20 tick 约为 1 秒。
        # Time values are in server ticks; 20 ticks are about one second at 20 TPS.
    """.trimIndent()

    private val sections = mapOf(
        "channels" to """
            # 显示通道 / Display channels
            # 分别控制头顶文字、聊天、玩家列表和向 Text Placeholder API 导出。
            # Enable overhead names, chat, tab list and placeholder exports independently.
            # 可选 headRenderTemplate、chatTemplate、tabListTemplate 覆盖各自的第一行模板；
            # 不设置时继承 firstLineTemplate，空列表 [] 表示该通道不使用第一行。
            # Optional per-channel templates inherit firstLineTemplate when omitted; [] disables the line.
        """.trimIndent(),
        "equipment" to """
            # 装备数量上限 / Equipment limits
            # 每名玩家可装备的前缀、后缀数量，范围 0–10；0 表示禁用该槽位。
            # Maximum prefixes and suffixes per player: 0–10; 0 disables the slot.
        """.trimIndent(),
        "nickname" to """
            # 昵称 / Nicknames
            # 长度范围、正则格式、保留名称、总开关及菜单预设。
            # Length limits, regular expression, reserved names, global switch and menu presets.
            # presets 按菜单顺序排列；自定义昵称还需要 fancycrests.nickname.set 权限。
            # List presets in menu order; custom input also requires fancycrests.nickname.set.
        """.trimIndent(),
        "permissions" to """
            # 内置权限 / Built-in permissions
            # nodes 按玩家 UUID 配置 allow 和 deny 列表；明确拒绝优先。
            # Set allow and deny lists per player UUID; explicit denies take priority.
            # 示例 / Example:
            #   nodes:
            #     "00000000-0000-0000-0000-000000000000":
            #       allow: ["fancycrests.nickname.set"]
            #       deny: ["fancycrests.nickname.bypass"]
        """.trimIndent(),
        "firstLineTemplate" to """
            # 第一行模板 / First-line template
            # 按顺序拼接 prefixes、name 和 suffixes；separator 控制分隔符。
            # Combine prefixes, name and suffixes in order; separator joins the pieces.
            # separatorStyle 可选，用 & 色码设置分隔符样式。
            # separatorStyle is optional and accepts & colour codes.
        """.trimIndent(),
        "secondLineRules" to """
            # 旧版第二行规则 / Legacy second-line rules
            # 按 priority 从高到低选择第一条匹配 dimension 和 permission 的规则。
            # The highest-priority rule matching its dimension and permission is selected.
            # template 支持色码和占位符；refreshTicks 控制动态内容的刷新周期。
            # template accepts colour codes and placeholders; refreshTicks controls refreshes.
        """.trimIndent(),
        "conditions" to """
            # 命名条件 / Named conditions
            # 使用 %condition:名称% 引用；type 可为 AND 或 OR，默认 AND。
            # Reference with %condition:name%; type is AND or OR, defaulting to AND.
            # 支持 =、==、!=、<、<=、>、>= 和 permission:节点，可嵌套其他条件。
            # Comparisons, permission:node and nested conditions are supported.
            # 示例：将示例添加到下方 conditions 映射中 / Example entry:
            #   staff:
            #     conditions: ["permission:example.staff"]
            #     type: AND
            #     true: "&aStaff"
            #     false: ""
        """.trimIndent(),
        "nametag" to """
            # 多行头顶文字 / Multi-line nametags
            # lines 从上到下排列，最多 255 行；content 支持色码、占位符和命名条件。
            # Lines are ordered top to bottom, up to 255; content accepts placeholders and colours.
            # seeThrough 控制穿墙；refreshTicks 为 1–72000，默认 20。
            # seeThrough controls visibility through blocks; refreshTicks is 1–72000, default 20.
            # selfVisible 控制是否允许本人查看；玩家还可在菜单或用 /fancycrests nametag on|off 切换。
            # selfVisible permits self-view; each player also has their own menu/command switch.
        """.trimIndent(),
        "render" to """
            # 显示距离与位置 / Render distance and offsets
            # distanceBlocks 范围 8–128；偏移量相对于玩家头顶，Y 向上为正。
            # distanceBlocks is 8–128; offsets are relative to the player, with positive Y upwards.
            # 多行布局的行距由 firstLineOffset.y 与 secondLineOffset.y 的差值决定。
            # Multi-line spacing comes from the difference between the two Y offsets.
        """.trimIndent(),
        "titles" to """
            # 称号列表 / Title definitions
            # 每条使用唯一 id；slot 为 prefix 或 suffix，text 支持 & 色码。
            # Each title needs a unique id; slot is prefix or suffix and text accepts & colours.
            # permission、category、iconItem 可省略；默认图标为 minecraft:name_tag。
            # permission, category and iconItem are optional; the default icon is minecraft:name_tag.
            # 示例：将示例添加到下方 titles 列表中 / Example entry:
            #   - id: example
            #     slot: prefix
            #     displayName: Example
            #     text: "&a[Example]"
            #     iconItem: minecraft:name_tag
            #     sortOrder: 0
        """.trimIndent(),
    )

    private val nametagExample = """
        # 可选：添加下面的 nametag 配置以替换旧版两行头顶显示。
        # Optional: add this nametag section to replace the legacy two-line display.
        # nametag:
        #   lines:
        #     - content: "%fancycrests:display%"
        #       seeThrough: false
        #       refreshTicks: 20
        #       selfVisible: true
    """.trimIndent()

    private val rootKey = Regex("^([A-Za-z][A-Za-z0-9_-]*):(?:\\s.*|$)")

    /** Input is a generated YAML document, or an existing document with no comments. */
    fun annotate(yaml: String): String {
        val out = StringBuilder(introduction).append('\n')
        var section = ""
        var listHasEntry = false
        var hasNametag = false
        for (line in yaml.lineSequence()) {
            val match = rootKey.find(line)
            if (match != null) {
                section = match.groupValues[1]
                listHasEntry = false
                if (section == "nametag") hasNametag = true
                sections[section]?.let { out.append('\n').append(it).append('\n') }
            }
            if ((section == "titles" || section == "secondLineRules") && line.startsWith("- id:")) {
                if (listHasEntry) out.append('\n')
                listHasEntry = true
            }
            out.append(line).append('\n')
        }
        if (!hasNametag) {
            out.append('\n').append(sections.getValue("nametag")).append('\n')
            out.append(nametagExample).append('\n')
        }
        return out.toString().trimEnd() + "\n"
    }
}
