package dev.fancycrests.core.config

import java.nio.file.Files
import java.nio.file.Path

internal fun writeSplitConfig(file: Path, main: String = "layout: split\ndisplay: {nameTemplate: [{type: name}]}", titles: String = "titles: {}") {
    Files.writeString(file.resolveSibling("titles.yaml"), titles)
    Files.writeString(file.resolveSibling("permissions.yaml"), "permissions: {nodes: {}}")
    Files.writeString(file, main)
}
