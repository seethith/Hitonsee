package com.par9uet.jm.data.models

private val PLACEHOLDER_TITLES = setOf("zq", "test", "demo", "null", "none", "tmp", "temp")

/**
 * 识别 JM 官方接口中混入的后台空壳草稿 / 测试占位条目
 * （例如连续 ID 的 name="zq", author="", description="", update_at=0）。
 *
 * 判定刻意保守，只要有作者或简介就绝不误杀；
 * 仅在既无作者又无简介时，拦截明显空壳占位条目。
 */
fun isJmPlaceholderComic(
    id: Int,
    name: String?,
    authors: Collection<String>,
    description: String? = null,
    updateAt: Long? = null,
): Boolean {
    if (id <= 0) return true
    val trimmedName = name?.trim().orEmpty()
    if (trimmedName.isEmpty()) return true
    val hasAuthor = authors.any { it.isNotBlank() }
    val hasDescription = !description.isNullOrBlank()
    if (hasAuthor || hasDescription) return false

    val lower = trimmedName.lowercase()
    if (lower in PLACEHOLDER_TITLES) return true
    if (lower.length <= 3 && lower.all { it in 'a'..'z' || it in '0'..'9' }) return true
    if (
        updateAt != null &&
        updateAt == 0L &&
        lower.length <= 6 &&
        lower.all { it in 'a'..'z' || it in '0'..'9' || it == '_' || it == '-' }
    ) {
        return true
    }
    return false
}
