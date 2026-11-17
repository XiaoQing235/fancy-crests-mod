package dev.fancycrests.core.config

/** Adds administrator-facing guidance without changing configuration values. */
internal object ConfigYamlComments {
    private val introduction = """
        # Fancy Crests configuration
        # After editing, use /fancycrests validate and /fancycrests reload.
        # Quote text containing colour codes or placeholders, such as "&aVIP" or "%player%".
        # Time values are in server ticks; 20 ticks are about one second at 20 TPS.
    """.trimIndent()

    private val sections = mapOf(
        "channels" to """
            # Display channels
            # Enable overhead names, chat, tab list and placeholder exports independently.
            # Optional overrides: headRenderTemplate, chatTemplate and tabListTemplate.
            # Optional per-channel templates inherit firstLineTemplate when omitted; [] disables the line.
        """.trimIndent(),
        "equipment" to """
            # Equipment limits
            # Maximum prefixes and suffixes per player: 0-10; 0 disables the slot.
        """.trimIndent(),
        "nickname" to """
            # Nicknames
            # Length limits, regular expression, reserved names, global switch and menu presets.
            # List presets in menu order; custom input also requires fancycrests.nickname.set.
        """.trimIndent(),
        "permissions" to """
            # Built-in permissions
            # Set allow and deny lists per player UUID; explicit denies take priority.
            # Example:
            #   nodes:
            #     "00000000-0000-0000-0000-000000000000":
            #       allow: ["fancycrests.nickname.set"]
            #       deny: ["fancycrests.nickname.bypass"]
        """.trimIndent(),
        "firstLineTemplate" to """
            # First-line template
            # Combine prefixes, name and suffixes in order; separator joins the pieces.
            # separatorStyle is optional and accepts & colour codes.
        """.trimIndent(),
        "secondLineRules" to """
            # Legacy second-line rules
            # The highest-priority rule matching its dimension and permission is selected.
            # template accepts colour codes and placeholders; refreshTicks controls refreshes.
        """.trimIndent(),
        "conditions" to """
            # Named conditions
            # Reference with %condition:name%; type is AND or OR, defaulting to AND.
            # Operators: =, ==, !=, <, <=, >, >= and permission:node; conditions may be nested.
            # Example entry (replace {} with a mapping before adding it):
            #   staff:
            #     conditions: ["permission:example.staff"]
            #     type: AND
            #     true: "&aStaff"
            #     false: ""
        """.trimIndent(),
        "nametag" to """
            # Multi-line nametags
            # Lines are ordered top to bottom, up to 255; content accepts colours, placeholders and conditions.
            # seeThrough controls visibility through blocks; refreshTicks is 1-72000, default 20.
            # selfVisible permits self-view; players can also use the menu or /fancycrests nametag on|off.
        """.trimIndent(),
        "render" to """
            # Render distance and offsets
            # distanceBlocks is 8-128; offsets are relative to the player, with positive Y upwards.
            # Multi-line spacing comes from the difference between the two Y offsets.
        """.trimIndent(),
        "titles" to """
            # Title definitions
            # Each title needs a unique id; slot is prefix or suffix and text accepts & colours.
            # permission, category and iconItem are optional; the default icon is minecraft:name_tag.
            # Example entry (replace [] with a block list before adding it):
            #   - id: example
            #     slot: prefix
            #     displayName: Example
            #     text: "&a[Example]"
            #     iconItem: minecraft:name_tag
            #     sortOrder: 0
        """.trimIndent(),
    )

    private val nametagExample = """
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
