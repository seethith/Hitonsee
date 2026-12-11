package com.par9uet.jm.network

import com.google.gson.JsonElement
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.selects.select
import io.github.jukomu.jmcomic.core.constant.JmConstants
import okhttp3.Cookie
import okhttp3.Response
import java.io.IOException

internal class EmbeddedLoginRouteUnavailableException : IOException("没有可确认登录服务的 API 线路")

/** A selected manual line can carry authenticated work when it has a usable session. */
internal fun selectEmbeddedAuthenticatedHost(
    candidates: List<String>,
    manualHost: String?,
    preferredSessionHost: String?,
    stored: List<Cookie>,
    requireStoredSession: Boolean = false,
): String? = manualHost?.takeIf { it in candidates && hasEmbeddedSessionCookie(stored, it) }
    ?: preferredSessionHost?.takeIf { it in candidates && hasEmbeddedSessionCookie(stored, it) }
    ?: candidates.firstOrNull { hasEmbeddedSessionCookie(stored, it) }
    ?: candidates.firstOrNull()?.takeUnless { requireStoredSession }

internal fun EmbeddedApiLine.hasRecentProtocolSuccess(now: Long): Boolean =
    retryAfter <= now && lastSuccessAt?.let { now - it in 0L..60_000L } == true

/** Race a fixed set of probes while preserving an explicit or already authenticated choice. */
internal suspend fun selectEmbeddedLoginHost(
    candidates: List<String>,
    preferredHost: String? = null,
    supported: suspend (String) -> Boolean,
): String? = coroutineScope {
    val attempts = candidates.distinct().take(3).associateWith { host -> async { supported(host) } }
    val pending = attempts.toMutableMap()
    try {
        val preferred = preferredHost?.let(pending::remove)
        if (preferred?.await() == true) return@coroutineScope preferredHost
        while (pending.isNotEmpty()) {
            val (host, usable) = select<Pair<String, Boolean>> {
                pending.forEach { (candidate, result) -> result.onAwait { candidate to it } }
            }
            if (usable) return@coroutineScope host
            pending.remove(host)
        }
        null
    } finally {
        attempts.values.forEach { if (!it.isCompleted) it.cancel() }
    }
}

/** The SDK's signed public settings endpoint establishes API compatibility without a session. */
internal fun embeddedPublicApiProbeRequest(host: String) = embeddedApiGet(host, JmConstants.API_SETTING)

internal fun Response.validateEmbeddedPublicApiProbe() {
    val payload = readEmbeddedPayload()
    if (!payload.isJsonObject || payload.asJsonObject.size() == 0) throw embeddedResponseFailure()
}

/** Require the fields used by synchronization before the permissive SDK parser supplies defaults. */
internal fun requireEmbeddedFavoritePayload(
    payload: JsonElement,
    requireFolderCatalog: Boolean = false,
): EmbeddedFavoritePageFields {
    val body = payload.takeIf(JsonElement::isJsonObject)?.asJsonObject ?: throw embeddedResponseFailure()
    if (body.get("code").protocolNumber() == 401) {
        throw EmbeddedApiException(EmbeddedApiFailure(EmbeddedApiFailureKind.BUSINESS, 401))
    }
    val list = body.get("list")?.takeIf(JsonElement::isJsonArray)?.asJsonArray ?: throw embeddedResponseFailure()
    val total = body.get("total").protocolNumber() ?: throw embeddedResponseFailure()
    if (total < 0) throw embeddedResponseFailure()
    // Duplicates or stale totals are pagination evidence. The optional count is only a hint.
    val count = body.get("count").protocolNumber()?.takeIf { it > 0 }
    val fields = EmbeddedFavoritePageFields(total, list.size(), count)
    if (list.any { row -> row.takeIf(JsonElement::isJsonObject)?.asJsonObject?.get("id").protocolNumber()?.let { it > 0 } != true }) {
        throw embeddedResponseFailure()
    }
    val folders = body.get("folder_list")
    if (folders == null || folders.isJsonNull) {
        if (requireFolderCatalog) throw embeddedResponseFailure()
        return fields
    }
    if (!folders.isJsonArray) throw embeddedResponseFailure()
    val seen = mutableSetOf<Int>()
    for (folder in folders.asJsonArray) {
        val value = folder.takeIf(JsonElement::isJsonObject)?.asJsonObject ?: throw embeddedResponseFailure()
        val id = value.get("FID").protocolNumber() ?: throw embeddedResponseFailure()
        val name = value.get("name")?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString
        if (id < 0 || !seen.add(id) || name.isNullOrBlank()) throw embeddedResponseFailure()
    }
    return fields
}

private fun JsonElement?.protocolNumber(): Int? = this?.takeIf(JsonElement::isJsonPrimitive)?.asString?.toIntOrNull()
