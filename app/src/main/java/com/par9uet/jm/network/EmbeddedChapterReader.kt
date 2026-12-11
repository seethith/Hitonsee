package com.par9uet.jm.network

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.par9uet.jm.core.network.ChapterTraceEndpoint
import com.par9uet.jm.core.network.OfficialApiSignature
import com.par9uet.jm.core.network.NetworkTestOperation
import com.par9uet.jm.core.network.NetworkTestOutcome
import com.par9uet.jm.core.network.NetworkTestTrace
import com.par9uet.jm.utils.log
import io.github.jukomu.jmcomic.api.exception.ParseResponseException
import io.github.jukomu.jmcomic.api.model.JmImage
import io.github.jukomu.jmcomic.core.constant.JmConstants
import io.github.jukomu.jmcomic.core.parser.ApiParser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit

internal sealed interface EmbeddedChapterLoad {
    data class Images(
        val albumId: String?,
        val scrambleId: String?,
        val images: List<JmImage>,
    ) : EmbeddedChapterLoad

    data class Empty(val expectedPages: Boolean, val confirmedZero: Boolean = false) : EmbeddedChapterLoad
    data class Failed(val failures: List<EmbeddedApiFailure>) : EmbeddedChapterLoad
}

/** The SDK caches getPhoto() even when empty. Reuse its public parsers for uncached, route-bound reads. */
internal class EmbeddedChapterReader(
    private val client: OkHttpClient,
    private val routes: EmbeddedDomainPinning,
) {
    suspend fun load(id: String): EmbeddedChapterLoad = NetworkTestTrace.trackChapterLoad(
        outcome = { result: EmbeddedChapterLoad ->
            when (result) {
                is EmbeddedChapterLoad.Images -> NetworkTestOutcome.SUCCESS
                is EmbeddedChapterLoad.Empty -> NetworkTestOutcome.EMPTY_CONTENT
                is EmbeddedChapterLoad.Failed -> result.failures.first().traceOutcome()
            }
        },
    ) {
        withTimeoutOrNull(CHAPTER_DEADLINE_MS) { loadOnAvailableRoutes(id) }
            ?: EmbeddedChapterLoad.Failed(listOf(EmbeddedApiFailure(EmbeddedApiFailureKind.TIMEOUT)))
    }

    private suspend fun loadOnAvailableRoutes(id: String): EmbeddedChapterLoad {
        val endpoint = EmbeddedApiEndpoint.CHAPTER
        val tried = mutableSetOf<String>()
        var probe: EmbeddedCooldownProbe? = null
        try {
            val failures = mutableListOf<EmbeddedApiFailure>()
            var sawEmpty = false
            var expectedPages = false
            var confirmedZero = true
            var attemptNumber = 0
            val generation = routes.currentGeneration()
            while (tried.size < MAX_CHAPTER_HOSTS) {
                val ready = routes.candidates(excluding = tried, endpoint = endpoint).firstOrNull()
                val host = if (ready != null) ready else {
                    if (probe != null) break
                    val remaining = routes.state.value.lines.map { it.host }.toSet() - tried
                    val standby = routes.acquireCooldownProbe(endpoint, remaining) ?: break
                    probe = standby
                    NetworkTestTrace.record(NetworkTestOperation.CHAPTER, NetworkTestOutcome.COOLDOWN_PROBE, standby.host)
                    standby.host
                }
                tried += host
                val photo = attempt(host, ChapterTraceEndpoint.CHAPTER, generation, ++attemptNumber) { readPhoto(host, id) }
                if (photo is EmbeddedChapterLoad.Images) return photo
                // An unreachable host or a server hold applies to both reading paths here.
                val read = if (photo is EmbeddedChapterLoad.Failed && photo.failures.any {
                        it.kind == EmbeddedApiFailureKind.DNS || it.kind == EmbeddedApiFailureKind.TLS ||
                            it.retryAfterMillis != null || it.code == 429
                    }
                ) null else attempt(host, ChapterTraceEndpoint.COMIC_READ, generation, ++attemptNumber) { readComic(host, id) }
                if (read is EmbeddedChapterLoad.Images) return read
                val empties = listOfNotNull(photo, read).filterIsInstance<EmbeddedChapterLoad.Empty>()
                val routeFailures = listOfNotNull(photo, read).filterIsInstance<EmbeddedChapterLoad.Failed>()
                    .flatMap { it.failures }
                failures += routeFailures
                sawEmpty = sawEmpty || empties.isNotEmpty()
                expectedPages = expectedPages || empties.any { it.expectedPages }
                val routeConfirmedZero = empties.size == 2 && empties.all { it.confirmedZero }
                confirmedZero = confirmedZero && routeConfirmedZero
                // A missing page count alone cannot establish that an empty list is legitimate.
                if (routeConfirmedZero || (empties.isEmpty() && routeFailures.none { it.retryable || it.retryAfterMillis != null })) break
            }
            return when {
                expectedPages || (sawEmpty && failures.none { it.retryable || it.retryAfterMillis != null }) ->
                    EmbeddedChapterLoad.Empty(expectedPages, confirmedZero)
                failures.isNotEmpty() -> EmbeddedChapterLoad.Failed(failures.distinct())
                else -> {
                    val failure = routes.unavailableFailure(endpoint)
                    NetworkTestTrace.record(NetworkTestOperation.CHAPTER, failure.traceOutcome())
                    EmbeddedChapterLoad.Failed(listOf(failure))
                }
            }
        } finally {
            probe?.close()
        }
    }

    private suspend fun attempt(
        host: String,
        endpoint: ChapterTraceEndpoint,
        generation: Long,
        attemptNumber: Int,
        block: suspend () -> EmbeddedChapterLoad,
    ): EmbeddedChapterLoad {
        currentCoroutineContext().ensureActive()
        val start = System.nanoTime()
        val result = try {
            block()
        } catch (error: CancellationException) {
            throw error
        } catch (error: IOException) {
            EmbeddedChapterLoad.Failed(listOf(error.toEmbeddedApiFailure()))
        } catch (_: ParseResponseException) {
            EmbeddedChapterLoad.Failed(listOf(embeddedResponseFailure().failure))
        } catch (_: IllegalStateException) {
            EmbeddedChapterLoad.Failed(listOf(embeddedResponseFailure().failure))
        } catch (_: NumberFormatException) {
            EmbeddedChapterLoad.Failed(listOf(embeddedResponseFailure().failure))
        }
        currentCoroutineContext().ensureActive()
        val failure = when (result) {
            is EmbeddedChapterLoad.Images -> null
            is EmbeddedChapterLoad.Empty -> EmbeddedApiFailure(EmbeddedApiFailureKind.EMPTY_IMAGES)
            is EmbeddedChapterLoad.Failed -> result.failures.first()
        }
        val elapsed = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start)
        // An empty chapter is specific to its ID. Keep other requests' route health intact.
        if (result !is EmbeddedChapterLoad.Empty) {
            routes.record(host, generation, elapsed, failure, endpoint = EmbeddedApiEndpoint.CHAPTER)
        }
        NetworkTestTrace.record(
            NetworkTestOperation.CHAPTER, failure.traceOutcome(), host,
            httpStatus = failure?.takeIf { it.kind == EmbeddedApiFailureKind.HTTP || it.kind == EmbeddedApiFailureKind.ENDPOINT }?.code,
            businessCode = failure?.takeIf { it.kind == EmbeddedApiFailureKind.BUSINESS }?.code,
            durationMs = elapsed,
            attempt = attemptNumber,
            chapterEndpoint = endpoint,
        )
        if (failure != null) log("EmbeddedApi", "host=$host endpoint=$endpoint failure=${failure.description()}")
        return result
    }

    private suspend fun readPhoto(host: String, id: String): EmbeddedChapterLoad = coroutineScope {
        val templateRequired = CompletableDeferred<Unit>()
        val template = async<Result<String>?> {
            val required = withTimeoutOrNull(TEMPLATE_OVERLAP_DELAY_MS) {
                templateRequired.await()
                true
            } ?: false
            val speculative = !required && speculativeTemplates.tryAcquire()
            if (!required && !speculative) return@async null
            try {
                Result.success(readScramble(host, id))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Result.failure(error)
            } finally {
                if (speculative) speculativeTemplates.release()
            }
        }
        try {
            val payload = chapterPayload(host, JmConstants.API_CHAPTER, id)
            validateChapterImages(payload, id)?.let { return@coroutineScope it }
            val scramble = payload.get("scramble_id")?.positiveInt()?.toString() ?: run {
                templateRequired.complete(Unit)
                template.await()?.getOrThrow() ?: readScramble(host, id)
            }
            val photo = ApiParser.parsePhoto(payload.toString(), scramble)
            val images = photo.images().orEmpty().ifEmpty { throw embeddedResponseFailure() }
            EmbeddedChapterLoad.Images(photo.albumId(), photo.scrambleId(), images)
        } finally {
            template.cancel()
        }
    }

    private suspend fun readComic(host: String, id: String): EmbeddedChapterLoad {
        val payload = chapterPayload(host, JmConstants.API_COMIC_READ, id)
        validateChapterImages(payload, id)?.let { return it }
        val album = ApiParser.parseComicRead(payload.toString())
        val images = album.images().orEmpty().ifEmpty { throw embeddedResponseFailure() }
        return EmbeddedChapterLoad.Images(album.id(), album.scrambleId(), images)
    }

    private suspend fun chapterPayload(host: String, endpoint: String, id: String): JsonObject =
        chapterCall(chapterRequest(host, endpoint, id)).readEmbeddedResponse { response ->
            val data = response.readEmbeddedPayload(allowMissingComic = true)
            if (!data.isJsonObject) throw embeddedResponseFailure()
            data.asJsonObject
        }

    private suspend fun readScramble(host: String, id: String): String {
        val request = chapterRequest(host, JmConstants.API_CHAPTER_VIEW_TEMPLATE, id) {
            addQueryParameter("mode", "vertical")
            addQueryParameter("page", "0")
            addQueryParameter("app_img_shunt", "1")
            addQueryParameter("express", "off")
            addQueryParameter("v", (System.currentTimeMillis() / 1_000).toString())
        }
        return chapterCall(request).readEmbeddedResponse { ApiParser.parsePhotoScrambleId(it.readEmbeddedTemplate()) }
    }

    private fun chapterCall(request: Request): Call = client.newCall(request).apply {
        timeout().timeout(CHAPTER_ATTEMPT_SECONDS, TimeUnit.SECONDS)
    }

    private fun chapterRequest(
        host: String,
        endpoint: String,
        id: String,
        parameters: HttpUrl.Builder.() -> Unit = {},
    ): Request = embeddedApiGet(host, endpoint) {
        addQueryParameter("id", id)
        parameters()
    }.newBuilder()
        .header("Cache-Control", "no-cache, no-store")
        .tag(EmbeddedApiRouteOverride::class.java, EmbeddedApiRouteOverride(host, validateAtCaller = true))
        .build()

    companion object {
        private const val MAX_CHAPTER_HOSTS = 2
        private const val CHAPTER_ATTEMPT_SECONDS = 6L
        private const val CHAPTER_DEADLINE_MS = 24_000L
        private const val TEMPLATE_OVERLAP_DELAY_MS = 175L
        private val speculativeTemplates = Semaphore(1)
    }
}

/** A valid empty array is a content outcome even when chapter metadata proves pages are missing. */
internal fun validateChapterImages(payload: JsonObject, id: String): EmbeddedChapterLoad.Empty? {
    val chapterId = payload.get("id")?.takeIf { it.isJsonPrimitive }?.asString
    val images = payload.get("images")
    // The SDK maps its missing-comic sentinel to id -1 and an empty array.
    if (chapterId == "-1" && images?.isJsonArray == true && images.asJsonArray.isEmpty) {
        return EmbeddedChapterLoad.Empty(expectedPages = false)
    }
    if (chapterId != null && chapterId != id) throw embeddedResponseFailure()
    val pageCount = payload.get("total_page")?.takeIf { it.isJsonPrimitive }?.asString?.toIntOrNull()
    val empty = EmbeddedChapterLoad.Empty(
        expectedPages = chapterId == id && pageCount != null && pageCount > 0,
        confirmedZero = chapterId == id && pageCount == 0,
    )
    if ((images == null || images.isJsonNull) && chapterId == id) {
        return empty
    }
    val items = images?.takeIf { it.isJsonArray }?.asJsonArray ?: throw embeddedResponseFailure()
    if (items.isEmpty) return empty
    if (chapterId != id) throw embeddedResponseFailure()
    items.forEach { item ->
        val filename = if (item.isJsonObject) item.asJsonObject.get("image") else item
        if (filename?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString.isNullOrBlank()) {
            throw embeddedResponseFailure()
        }
    }
    return null
}

private fun JsonElement.positiveInt(): Int? = takeIf { it.isJsonPrimitive }
    ?.asString?.toIntOrNull()?.takeIf { it > 0 }

internal fun embeddedApiGet(
    host: String,
    path: String,
    parameters: HttpUrl.Builder.() -> Unit = {},
): Request {
    val time = (System.currentTimeMillis() / 1_000).toString()
    val url = HttpUrl.Builder().scheme("https").host(host).addPathSegment(path).apply(parameters).build()
    return Request.Builder().url(url)
        .header("Tokenparam", OfficialApiSignature.tokenParam(time))
        .header("Token", OfficialApiSignature.token(time))
        .build()
}

/** Fully consume the bounded response while cancellation can still interrupt its OkHttp call. */
internal suspend fun <T> Call.readEmbeddedResponse(transform: (Response) -> T): T =
    suspendCancellableCoroutine { continuation ->
        continuation.invokeOnCancellation { cancel() }
        enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                continuation.resumeWith(Result.failure(e))
            }

            override fun onResponse(call: Call, response: Response) {
                continuation.resumeWith(runCatching { response.use(transform) })
            }
        })
    }
