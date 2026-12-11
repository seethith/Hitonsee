package com.par9uet.jm.network

import com.google.gson.GsonBuilder
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.Strictness
import com.par9uet.jm.core.network.NetworkTestOutcome
import com.par9uet.jm.core.network.SafeNetworkFailure
import io.github.jukomu.jmcomic.core.constant.JmConstants
import io.github.jukomu.jmcomic.core.crypto.JmCryptoTool
import okhttp3.Response
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import java.io.IOException
import java.io.InterruptedIOException
import java.net.UnknownHostException
import java.time.Instant
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import javax.net.ssl.SSLException

internal class EmbeddedApiException(val failure: EmbeddedApiFailure) :
    IOException(failure.description()), SafeNetworkFailure {
    override val publicDescription: String get() = failure.description()
    override val statusCode: Int? get() = failure.code
}

internal fun Throwable.isEmbeddedRouteFailure(): Boolean =
    generateSequence(this) { it.cause }.filterIsInstance<EmbeddedApiException>().any { it.failure.retryable }

internal fun Throwable.isTransientEmbeddedServerFailure(): Boolean =
    generateSequence(this) { it.cause }.filterIsInstance<EmbeddedApiException>().any {
        val failure = it.failure
        failure.retryable && (
            failure.kind == EmbeddedApiFailureKind.TRANSPORT ||
                failure.kind == EmbeddedApiFailureKind.TIMEOUT ||
                (failure.code in setOf(500, 502, 503, 504) &&
                    (failure.kind == EmbeddedApiFailureKind.HTTP || failure.kind == EmbeddedApiFailureKind.BUSINESS))
        )
    }

internal fun IOException.toEmbeddedApiFailure(): EmbeddedApiFailure = when (this) {
    is EmbeddedApiException -> failure
    is UnknownHostException -> EmbeddedApiFailure(EmbeddedApiFailureKind.DNS, retryable = true)
    is SSLException -> EmbeddedApiFailure(EmbeddedApiFailureKind.TLS, retryable = true)
    is InterruptedIOException -> EmbeddedApiFailure(EmbeddedApiFailureKind.TIMEOUT, retryable = true)
    else -> EmbeddedApiFailure(EmbeddedApiFailureKind.TRANSPORT, retryable = true)
}

internal fun embeddedResponseFailure(): EmbeddedApiException =
    EmbeddedApiException(EmbeddedApiFailure(EmbeddedApiFailureKind.RESPONSE, retryable = true))

private val apiJson = GsonBuilder().setStrictness(Strictness.STRICT).create()
private const val MAX_API_BYTES = 4L * 1024 * 1024

internal fun Response.requireEmbeddedHttpSuccess() {
    if (!isSuccessful) {
        val endpointUnavailable = (code == 404 || code == 401) && hasHtmlBody()
        val retryDelay = retryAfterDelayMs()
        throw EmbeddedApiException(EmbeddedApiFailure(
            if (endpointUnavailable) EmbeddedApiFailureKind.ENDPOINT else EmbeddedApiFailureKind.HTTP,
            code,
            retryable = retryDelay == null && (endpointUnavailable || code == 408 || code in 500..599),
            retryAfterMillis = retryDelay,
        ))
    }
}

private fun Response.retryAfterDelayMs(): Long? {
    val value = header("Retry-After")?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    value.toLongOrNull()?.let { seconds ->
        return seconds.takeIf { it > 0L }?.coerceAtMost(Long.MAX_VALUE / 1_000L)?.times(1_000L)
    }
    return runCatching {
        val retryAt = ZonedDateTime.parse(value, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant()
        (retryAt.toEpochMilli() - Instant.now().toEpochMilli()).takeIf { it > 0L }
    }.getOrNull()
}

private fun Response.hasHtmlBody(): Boolean {
    if (body.contentType()?.let { it.type == "text" && it.subtype == "html" } == true) return true
    val prefix = peekBody(256).string().trimStart('\uFEFF', ' ', '\n', '\r', '\t')
    return prefix.startsWith("<!doctype html", ignoreCase = true) || prefix.startsWith("<html", ignoreCase = true)
}

/** Preserve the protocol code SDK callers recognize while discarding the remote error text. */
internal fun Response.withSafeEmbeddedError(failure: EmbeddedApiFailure): Response {
    val safeBody = if (failure.kind == EmbeddedApiFailureKind.BUSINESS) {
        "{\"code\":${failure.code},\"data\":null}"
    } else {
        "{\"code\":$code}"
    }
    close()
    return newBuilder()
        .removeHeader("Content-Encoding")
        .removeHeader("Content-Length")
        .header("Content-Type", "application/json")
        .body(safeBody.toResponseBody("application/json".toMediaType()))
        .build()
}

private fun Response.readBoundedText(): String {
    if (body.contentLength() > MAX_API_BYTES) throw embeddedResponseFailure()
    val copy = peekBody(MAX_API_BYTES + 1)
    if (copy.contentLength() !in 1..MAX_API_BYTES) throw embeddedResponseFailure()
    return copy.string()
}

internal fun Response.readEmbeddedTemplate(): String {
    requireEmbeddedHttpSuccess()
    val html = readBoundedText()
    if (!html.contains("scramble_id", ignoreCase = true)) throw embeddedResponseFailure()
    return html
}

/** Validates the received HTTP and business status before any SDK model/cache sees it. */
internal fun Response.readEmbeddedEnvelope(): JsonObject {
    requireEmbeddedHttpSuccess()
    val text = readBoundedText()
    val json = try {
        apiJson.fromJson(text, JsonObject::class.java)
    } catch (_: RuntimeException) {
        throw embeddedResponseFailure()
    } ?: throw embeddedResponseFailure()
    val value = json.get("code")?.takeIf { it.isJsonPrimitive }?.asJsonPrimitive
    val businessCode = value?.takeIf { it.isNumber }?.asString?.toIntOrNull()
        ?: throw embeddedResponseFailure()
    if (businessCode != 200) {
        throw EmbeddedApiException(EmbeddedApiFailure(
            EmbeddedApiFailureKind.BUSINESS,
            businessCode,
            retryable = businessCode in 500..599,
        ))
    }
    return json
}

internal fun Response.readEmbeddedPayload(
    envelope: JsonObject = readEmbeddedEnvelope(),
    allowMissingComic: Boolean = false,
): JsonElement {
    val data = envelope.get("data")
    val encoded = when {
        data?.isJsonPrimitive == true && data.asJsonPrimitive.isString -> data.asString
        allowMissingComic && data?.isJsonArray == true && data.asJsonArray.isEmpty -> "[]"
        else -> throw embeddedResponseFailure()
    }
    val timestamp = request.header("Tokenparam")?.substringBefore(',') ?: throw embeddedResponseFailure()
    if (encoded.isBlank() && !allowMissingComic) throw embeddedResponseFailure()
    return try {
        val decoded = JmCryptoTool.decryptApiResponse(encoded, timestamp, JmConstants.APP_DATA_SECRET)
        apiJson.fromJson(decoded, JsonElement::class.java)?.takeUnless { it.isJsonNull }
            ?: throw embeddedResponseFailure()
    } catch (_: RuntimeException) {
        throw embeddedResponseFailure()
    }
}

internal fun Response.validateEmbeddedGet() {
    if (request.url.encodedPath == "/${JmConstants.API_CHAPTER_VIEW_TEMPLATE}") {
        readEmbeddedTemplate()
        return
    }
    val envelope = readEmbeddedEnvelope()
    // These SDK endpoints expect the standard encrypted JSON payload. Other endpoints may
    // accept raw JSON, a different salt, or lack data by design; their own adapter decodes it.
    when (val path = request.url.encodedPath) {
        EmbeddedApiEndpoint.COMMENTS.path -> {
            val payload = readEmbeddedPayload(envelope).takeIf { it.isJsonObject }?.asJsonObject
                ?: throw embeddedResponseFailure()
            val total = payload.get("total")?.takeIf { it.isJsonPrimitive }?.asString?.toIntOrNull()
            val list = payload.get("list")?.takeIf { it.isJsonArray }?.asJsonArray
            if (total == null || total < 0 || list == null || list.any { !it.isJsonObject }) {
                throw embeddedResponseFailure()
            }
        }
        EmbeddedApiEndpoint.FAVORITES.path -> {
            val url = request.url
            val allFolders = url.queryParameter("folder_id") in listOf(null, "0")
            val firstPage = url.queryParameter("page") in listOf(null, "1")
            requireEmbeddedFavoritePayload(readEmbeddedPayload(envelope), requireFolderCatalog = allFolders && firstPage)
        }
        in standardPayloadPaths -> readEmbeddedPayload(envelope)
    }
}

private val standardPayloadPaths = setOf(
    "/${JmConstants.API_SETTING}", "/${JmConstants.API_ALBUM}",
    "/${JmConstants.API_CHAPTER}", "/${JmConstants.API_COMIC_READ}",
    "/categories", "/search",
)

internal fun EmbeddedApiFailure?.traceOutcome(): NetworkTestOutcome = when (this?.kind) {
    null -> NetworkTestOutcome.SUCCESS
    EmbeddedApiFailureKind.DNS -> NetworkTestOutcome.DNS_ERROR
    EmbeddedApiFailureKind.TLS -> NetworkTestOutcome.TLS_ERROR
    EmbeddedApiFailureKind.TIMEOUT -> NetworkTestOutcome.TIMEOUT
    EmbeddedApiFailureKind.TRANSPORT -> NetworkTestOutcome.TRANSPORT_ERROR
    EmbeddedApiFailureKind.HTTP -> NetworkTestOutcome.HTTP_ERROR
    EmbeddedApiFailureKind.BUSINESS -> NetworkTestOutcome.BUSINESS_ERROR
    EmbeddedApiFailureKind.RESPONSE -> NetworkTestOutcome.INVALID_RESPONSE
    EmbeddedApiFailureKind.ENDPOINT -> NetworkTestOutcome.ENDPOINT_UNAVAILABLE
    EmbeddedApiFailureKind.EMPTY_IMAGES -> NetworkTestOutcome.EMPTY_CONTENT
    EmbeddedApiFailureKind.COOLDOWN -> NetworkTestOutcome.COOLDOWN
    EmbeddedApiFailureKind.NO_ROUTE -> NetworkTestOutcome.NO_ROUTE
}
