package com.par9uet.jm.data.models

enum class LauncherDisguise(
    val id: String,
    val label: String,
    val aliasClassName: String,
) {
    Default("default", "Hitonsee", ".DefaultLauncherAlias"),
    SystemTools("system_tools", "系统工具", ".SystemToolsLauncherAlias"),
    Gallery("gallery", "相册", ".GalleryLauncherAlias"),
    Calculator("calculator", "计算器", ".CalculatorLauncherAlias"),
    Calendar("calendar", "日历", ".CalendarLauncherAlias"),
    Notes("notes", "笔记", ".NotesLauncherAlias");

    companion object {
        fun fromId(id: String?): LauncherDisguise {
            return entries.firstOrNull { it.id == id } ?: Default
        }
    }
}
