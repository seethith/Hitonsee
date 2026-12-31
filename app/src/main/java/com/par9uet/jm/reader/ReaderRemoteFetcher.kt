package com.par9uet.jm.reader

import com.par9uet.jm.image.isClearlyNonImageContentType
import com.par9uet.jm.network.DeviceWebViewUserAgent
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

internal class ReaderBackgroundPreempted : Exception("后台图片请求让出网络槽位")

internal data class ReaderRemoteAttempt(
    val file: File,
    val url: String,
    val bounds: Pair<Int, Int>?,
)

internal enum class ReaderRemoteCandidate {
    SINGLE,
    PRIMARY,
    SECONDARY,
}

internal data class ReaderRemoteTiming(
    val durationMillis: Long,
    val ttfbMillis: Long?,
    val httpCode: Int?,
    val bytes: Long? = null,
    val bodyMillis: Long? = null,
)

internal interface ReaderRemoteObserver {
    fun onRequestStarted(url: String, candidate: ReaderRemoteCandidate, call: Call) = Unit
    fun onRequestCompleted(
        url: String,
        candidate: ReaderRemoteCandidate,
        timing: ReaderRemoteTiming,
        error: Throwable?,
    ) = Unit
    fun onImageValidated(url: HttpUrl) = Unit
    fun onHedgeSecondaryStarted() = Unit
    fun onHedgeLoserCanceled() = Unit
}

/**
 * Opens hedged candidates only through response headers. The winner alone gets a temporary file
 * and reads a response body; every opened response owns its network permit until closed.
 */
internal class ReaderRemoteFetcher(
    private val client: OkHttpClient,
    private val createTemporary: suspend () -> File,
    private val discardTemporary: (File) -> Unit,
    private val validateTemporary: (File) -> Pair<Int, Int>?,
    private val maxSourceBytes: Long,
    private val readChunkBytes: Int,
    private val observer: ReaderRemoteObserver = object : ReaderRemoteObserver {},
    private val networkGeneration: () -> Long = { 0L },
    private val headersTimeoutMillis: Long = 8_000L,
    private val clockMillis: () -> Long = {
        TimeUnit.NANOSECONDS.toMillis(System.nanoTime())
    },
    private val bodyStallGraceMillis: Long = DEFAULT_BODY_STALL_GRACE_MILLIS,
    private val bodyStallMinBytesPerSec: Long = DEFAULT_BODY_STALL_MIN_BYTES_PER_SEC,
    private val bodyStallMinRemainingBytes: Long = DEFAULT_BODY_STALL_MIN_REMAINING_BYTES,
) {
    suspend fun fetch(
        url: String,
        acquirePermit: suspend () -> ReaderNetworkPermit,
        shouldPreempt: () -> Boolean,
    ): Result<ReaderRemoteAttempt> = fetchCandidate(
        url = url,
        candidate = ReaderRemoteCandidate.SINGLE,
        acquirePermit = acquirePermit,
        shouldPreempt = shouldPreempt,
    )

    suspend fun fetchHedged(
        primaryUrl: String,
        secondaryUrl: String,
        delayMillis: Long,
        acquirePermit: suspend () -> ReaderNetworkPermit,
        shouldPreempt: () -> Boolean,
        primaryHeaderGraceMillis: (responseBytes: Long) -> Long = { 0L },
    ): ReaderRemoteAttempt = supervisorScope {
        val primary = startCandidate(primaryUrl, ReaderRemoteCandidate.PRIMARY, acquirePermit, shouldPreempt)
        var secondary: PendingCandidate? = null
        try {
            val earlyPrimary = withTimeoutOrNull(delayMillis) { primary.headers.await() }
            if (earlyPrimary != null) {
                val consumed = consumeWithBodyStallRescue(
                    winner = primary,
                    winnerResult = earlyPrimary,
                    rescueUrl = secondaryUrl,
                    rescueKind = ReaderRemoteCandidate.SECONDARY,
                    acquirePermit = acquirePermit,
                    shouldPreempt = shouldPreempt,
                )
                consumed.result.getOrNull()?.let { return@supervisorScope it }
                if (consumed.rescueAttempted) {
                    throw checkNotNull(consumed.result.exceptionOrNull())
                }
                return@supervisorScope fetchCandidate(
                    secondaryUrl, ReaderRemoteCandidate.SECONDARY, acquirePermit, shouldPreempt,
                ).getOrThrow()
            }
            val alternate = startCandidate(
                secondaryUrl, ReaderRemoteCandidate.SECONDARY, acquirePermit, shouldPreempt,
            )
            secondary = alternate
            val earliest = select<OpenedSelection> {
                primary.headers.onAwait { OpenedSelection(primary, alternate, it) }
                alternate.headers.onAwait { OpenedSelection(alternate, primary, it) }
            }
            val alternateBytes = earliest.result.getOrNull()?.response?.body?.contentLength()
            val grace = if (earliest.candidate === alternate && alternateBytes != null) {
                primaryHeaderGraceMillis(alternateBytes)
            } else 0L
            val preferred = if (grace > 0L) withTimeoutOrNull(grace) { primary.headers.await() } else null
            val first = if (preferred?.isSuccess == true) OpenedSelection(primary, alternate, preferred) else earliest
            if (first.result.isFailure) {
                return@supervisorScope first.other.consume(first.other.headers.await(), shouldPreempt).getOrThrow()
            }

            val canceled = first.other.discard()
            if (canceled) observer.onHedgeLoserCanceled()
            val heldForPrimary = grace > 0L && first.candidate === alternate
            val consumed = consumeWithBodyStallRescue(
                winner = first.candidate,
                winnerResult = first.result,
                rescueUrl = first.other.url,
                rescueKind = first.other.kind,
                acquirePermit = acquirePermit,
                shouldPreempt = shouldPreempt,
                sampleBodyTiming = !heldForPrimary,
            )
            consumed.result.getOrNull()?.let { return@supervisorScope it }
            if (consumed.rescueAttempted || !canceled) throw checkNotNull(consumed.result.exceptionOrNull())

            // The other call never read a body. If the header winner returns a bad image,
            // reopen that mirror once as a sequential recovery.
            fetchCandidate(first.other.url, first.other.kind, acquirePermit, shouldPreempt).getOrThrow()
        } finally {
            primary.discard()
            secondary?.discard()
        }
    }

    private fun CoroutineScope.startCandidate(
        url: String,
        kind: ReaderRemoteCandidate,
        acquirePermit: suspend () -> ReaderNetworkPermit,
        shouldPreempt: () -> Boolean,
    ): PendingCandidate {
        val opened = AtomicReference<ReaderOpenedRemote?>()
        val headers = async {
            openCandidate(url, kind, acquirePermit, shouldPreempt).also { opened.set(it.getOrNull()) }
        }
        return PendingCandidate(url, kind, opened, headers)
    }

    private suspend fun fetchCandidate(
        url: String,
        candidate: ReaderRemoteCandidate,
        acquirePermit: suspend () -> ReaderNetworkPermit,
        shouldPreempt: () -> Boolean,
    ): Result<ReaderRemoteAttempt> {
        val first = fetchCandidateOnce(url, candidate, acquirePermit, shouldPreempt)
        val failure = first.exceptionOrNull() as? ReaderImageException
        if (failure?.emptyResponse == true && !url.contains("ts=")) {
            // Mirror JMComic-Shelf: an empty CDN body often indicates a stale edge cache entry;
            // retry once with a timestamp query parameter to bust the CDN cache before failing over.
            val cacheBusted = appendCacheBustTimestamp(url)
            if (cacheBusted != null) {
                return fetchCandidateOnce(cacheBusted, candidate, acquirePermit, shouldPreempt)
            }
        }
        return first
    }

    private suspend fun fetchCandidateOnce(
        url: String,
        candidate: ReaderRemoteCandidate,
        acquirePermit: suspend () -> ReaderNetworkPermit,
        shouldPreempt: () -> Boolean,
    ): Result<ReaderRemoteAttempt> {
        val opened = openCandidate(url, candidate, acquirePermit, shouldPreempt)
        return opened.getOrNull()?.let { readOpened(it, shouldPreempt) } ?: Result.failure(
            opened.exceptionOrNull() ?: ReaderImageException("CDN 请求失败"),
        )
    }

    private fun appendCacheBustTimestamp(url: String): String? {
        val separator = if ('?' in url) '&' else '?'
        return "$url${separator}ts=${System.currentTimeMillis() / 1_000L}"
    }

    private suspend fun openCandidate(
        url: String,
        candidate: ReaderRemoteCandidate,
        acquirePermit: suspend () -> ReaderNetworkPermit,
        shouldPreempt: () -> Boolean,
    ): Result<ReaderOpenedRemote> {
        var permit: ReaderNetworkPermit? = null
        var call: Call? = null
        var response: Response? = null
        var generation = networkGeneration()
        var startedAt: Long? = null
        var headersMillis: Long? = null
        return try {
            permit = acquirePermit()
            if (shouldPreempt()) throw ReaderBackgroundPreempted()
            generation = networkGeneration()
            val start = clockMillis()
            startedAt = start
            call = client.newCall(imageRequest(url))
            response = awaitResponse(call, shouldPreempt) {
                observer.onRequestStarted(url, candidate, call)
                if (candidate == ReaderRemoteCandidate.SECONDARY) {
                    observer.onHedgeSecondaryStarted()
                }
            }
            headersMillis = (clockMillis() - start).coerceAtLeast(0L)
            if (!response.isSuccessful) {
                throw ReaderImageException("HTTP ${response.code}", httpCode = response.code)
            }
            if (isClearlyNonImageContentType(response.header("Content-Type"))) {
                throw ReaderImageException("图片响应格式无效")
            }
            val body = response.body
            val contentLength = body.contentLength()
            if (contentLength == 0L) throw ReaderImageException("图片响应为空", emptyResponse = true)
            if (contentLength > maxSourceBytes) {
                throw ReaderImageException("图片过大")
            }
            val opened = ReaderOpenedRemote(
                url = url,
                candidate = candidate,
                call = call,
                response = response,
                permit = permit,
                ttfbMillis = headersMillis,
                startedAt = start,
                networkGeneration = generation,
            )
            response = null
            permit = null
            Result.success(opened)
        } catch (error: CancellationException) {
            call?.cancel()
            throw error
        } catch (error: ReaderBackgroundPreempted) {
            call?.cancel()
            throw error
        } catch (error: OutOfMemoryError) {
            call?.cancel()
            throw error
        } catch (error: Throwable) {
            call?.cancel()
            if (startedAt != null && networkGeneration() == generation) {
                val timing = ReaderRemoteTiming(clockMillis() - startedAt, headersMillis, response?.code)
                observer.onRequestCompleted(url, candidate, timing, error)
            }
            Result.failure(error)
        } finally {
            try {
                response?.close()
            } finally {
                permit?.close()
            }
        }
    }

    private suspend fun awaitResponse(
        call: Call,
        shouldPreempt: () -> Boolean,
        onEnqueued: () -> Unit,
    ): Response {
        val completed = CompletableDeferred<Unit>()
        val pendingResponse = AtomicReference<Response?>()
        var delivered = false
        try {
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    completed.completeExceptionally(e)
                }

                override fun onResponse(call: Call, response: Response) {
                    pendingResponse.set(response)
                    if (!completed.complete(Unit)) pendingResponse.getAndSet(null)?.close()
                }
            })
            onEnqueued()
            withTimeoutOrNull(headersTimeoutMillis) {
                while (true) {
                    if (shouldPreempt()) throw ReaderBackgroundPreempted()
                    if (withTimeoutOrNull(PREEMPT_POLL_MILLIS) { completed.await() } != null) break
                }
            } ?: throw SocketTimeoutException("图片响应头超时")
            return checkNotNull(pendingResponse.getAndSet(null)).also { delivered = true }
        } finally {
            if (!delivered) {
                call.cancel()
                completed.cancel()
                pendingResponse.getAndSet(null)?.close()
            }
        }
    }

    private data class BodyConsumeResult(
        val result: Result<ReaderRemoteAttempt>,
        val rescueAttempted: Boolean,
    )

    /**
     * Reads the header-winner's body while watching throughput. If the stream crawls below
     * [bodyStallMinBytesPerSec] after [bodyStallGraceMillis] with substantial bytes remaining,
     * spawns a parallel rescue fetch on [rescueUrl]; whichever finishes first wins and the loser
     * is cancelled and cleaned up without leaking permits or temporary files.
     */
    private val bodyStallRescueSemaphore = kotlinx.coroutines.sync.Semaphore(1)

    private suspend fun consumeWithBodyStallRescue(
        winner: PendingCandidate,
        winnerResult: Result<ReaderOpenedRemote>,
        rescueUrl: String,
        rescueKind: ReaderRemoteCandidate,
        acquirePermit: suspend () -> ReaderNetworkPermit,
        shouldPreempt: () -> Boolean,
        sampleBodyTiming: Boolean = true,
    ): BodyConsumeResult {
        val opened = winnerResult.getOrNull()
            ?: return BodyConsumeResult(Result.failure(checkNotNull(winnerResult.exceptionOrNull())), false)
        val contentLength = opened.response.body.contentLength()
        val canRescue = bodyStallGraceMillis > 0L &&
            rescueUrl != winner.url &&
            (contentLength < 0L || contentLength > bodyStallMinRemainingBytes)
        if (!canRescue) {
            return BodyConsumeResult(
                winner.consume(winnerResult, shouldPreempt, sampleBodyTiming),
                rescueAttempted = false,
            )
        }

        val bytesRead = AtomicLong(0L)
        val bodyStartedAt = clockMillis()
        return supervisorScope {
            val primaryTask = async {
                winner.consume(winnerResult, shouldPreempt, sampleBodyTiming, bytesRead = bytesRead)
            }
            val stallSignal = CompletableDeferred<Unit>()
            val watchdog = launch {
                delay(bodyStallGraceMillis)
                while (isActive && primaryTask.isActive) {
                    val elapsed = (clockMillis() - bodyStartedAt).coerceAtLeast(1L)
                    val downloaded = bytesRead.get()
                    val rateBytesPerSec = downloaded * 1_000L / elapsed
                    val remaining = if (contentLength > 0L) {
                        (contentLength - downloaded).coerceAtLeast(0L)
                    } else {
                        Long.MAX_VALUE
                    }
                    if (rateBytesPerSec < bodyStallMinBytesPerSec && remaining >= bodyStallMinRemainingBytes) {
                        stallSignal.complete(Unit)
                        break
                    }
                    delay(BODY_STALL_POLL_MILLIS)
                }
            }

            val primaryFinishedFirst = select<Boolean> {
                primaryTask.onAwait { true }
                stallSignal.onAwait { false }
            }
            watchdog.cancel()
            if (primaryFinishedFirst) {
                return@supervisorScope BodyConsumeResult(primaryTask.await(), rescueAttempted = false)
            }
            // Limit global concurrent body-stall rescues to 1 so congested links never stampede
            // 6 streams into 12 competing streams.
            if (!bodyStallRescueSemaphore.tryAcquire()) {
                return@supervisorScope BodyConsumeResult(primaryTask.await(), rescueAttempted = false)
            }

            val rescueTask = async {
                fetchCandidate(rescueUrl, rescueKind, acquirePermit, shouldPreempt)
            }
            var winnerFile: File? = null
            try {
                val (firstDone, otherTask) = select<Pair<Result<ReaderRemoteAttempt>, Deferred<Result<ReaderRemoteAttempt>>>> {
                    primaryTask.onAwait { it to rescueTask }
                    rescueTask.onAwait { it to primaryTask }
                }
                if (firstDone.isSuccess) {
                    winnerFile = firstDone.getOrNull()?.file
                    cancelAndDiscardLoser(otherTask, winnerFile)
                    return@supervisorScope BodyConsumeResult(firstDone, rescueAttempted = true)
                }
                val secondDone = otherTask.await()
                winnerFile = secondDone.getOrNull()?.file
                BodyConsumeResult(secondDone, rescueAttempted = true)
            } finally {
                bodyStallRescueSemaphore.release()
                withContext(NonCancellable) {
                    cancelAndDiscardLoser(primaryTask, winnerFile)
                    cancelAndDiscardLoser(rescueTask, winnerFile)
                }
            }
        }
    }

    private suspend fun cancelAndDiscardLoser(
        task: Deferred<Result<ReaderRemoteAttempt>>,
        winnerFile: File?,
    ) {
        if (task.isActive) {
            task.cancel()
        }
        val completed = runCatching { task.await() }.getOrNull()
        val loserFile = completed?.getOrNull()?.file
        if (loserFile != null && loserFile != winnerFile) {
            discardTemporary(loserFile)
        }
    }

    private suspend fun readOpened(
        opened: ReaderOpenedRemote,
        shouldPreempt: () -> Boolean,
        sampleBodyTiming: Boolean = true,
        bytesRead: AtomicLong? = null,
    ): Result<ReaderRemoteAttempt> {
        val temporary = try {
            createTemporary()
        } catch (error: CancellationException) {
            opened.cancelAndClose()
            throw error
        } catch (error: OutOfMemoryError) {
            opened.cancelAndClose()
            throw error
        } catch (error: Throwable) {
            opened.close()
            return Result.failure(error)
        }
        val preempted = AtomicBoolean(false)
        return try {
            val bodyStartedAt = clockMillis()
            val lastProgressAt = AtomicLong(bodyStartedAt)
            val bytes = coroutineScope {
                val bodyFinished = AtomicBoolean(false)
                val preemptionWatcher = launch(start = CoroutineStart.UNDISPATCHED) {
                    try {
                        while (isActive) {
                            if (shouldPreempt()) {
                                preempted.set(true)
                                break
                            }
                            if (clockMillis() - lastProgressAt.get() > BODY_NO_PROGRESS_TIMEOUT_MILLIS) {
                                break
                            }
                            delay(PREEMPT_POLL_MILLIS)
                        }
                    } finally {
                        if (!bodyFinished.get()) opened.call.cancel()
                    }
                }
                try {
                    writeResponseBody(opened, temporary, shouldPreempt, preempted, bytesRead, lastProgressAt)
                } finally {
                    bodyFinished.set(true)
                    preemptionWatcher.cancelAndJoin()
                }
            }
            val bodyMillis = (clockMillis() - bodyStartedAt).coerceAtLeast(0L)
            opened.close()
            val bounds = validateTemporary(temporary)
            if (networkGeneration() == opened.networkGeneration) {
                // A held response may already have buffered data before body reading started.
                val directBodyMillis = bodyMillis.takeIf { sampleBodyTiming && opened.response.priorResponse == null }
                observer.onImageValidated(opened.response.request.url)
                observer.onRequestCompleted(opened.url, opened.candidate, opened.timing(bytes, directBodyMillis), null)
            }
            Result.success(ReaderRemoteAttempt(temporary, opened.url, bounds))
        } catch (error: CancellationException) {
            opened.call.cancel()
            discardTemporary(temporary)
            throw error
        } catch (error: ReaderBackgroundPreempted) {
            opened.call.cancel()
            discardTemporary(temporary)
            throw error
        } catch (error: OutOfMemoryError) {
            opened.call.cancel()
            discardTemporary(temporary)
            throw error
        } catch (error: Throwable) {
            opened.call.cancel()
            discardTemporary(temporary)
            if (preempted.get()) {
                throw ReaderBackgroundPreempted()
            }
            if (networkGeneration() == opened.networkGeneration) {
                observer.onRequestCompleted(opened.url, opened.candidate, opened.timing(), error)
            }
            Result.failure(error)
        } finally {
            opened.close()
        }
    }

    private suspend fun writeResponseBody(
        opened: ReaderOpenedRemote,
        target: File,
        shouldPreempt: () -> Boolean,
        preempted: AtomicBoolean,
        bytesRead: AtomicLong? = null,
        lastProgressAt: AtomicLong? = null,
    ): Long = runInterruptible(Dispatchers.IO) {
        val buffer = ByteArray(readChunkBytes)
        var total = 0L
        val body = opened.response.body
        FileOutputStream(target).use { output ->
            body.byteStream().use { input ->
                while (true) {
                    if (shouldPreempt()) {
                        preempted.set(true)
                        opened.call.cancel()
                        throw ReaderBackgroundPreempted()
                    }
                    val read = input.read(buffer)
                    if (read < 0) break
                    if (read == 0) continue
                    total += read
                    bytesRead?.set(total)
                    lastProgressAt?.set(clockMillis())
                    if (total > maxSourceBytes) throw ReaderImageException("图片过大")
                    output.write(buffer, 0, read)
                }
            }
        }
        if (total == 0L) throw ReaderImageException("图片响应为空", emptyResponse = true)
        total
    }

    private fun ReaderOpenedRemote.timing(bytes: Long? = null, bodyMillis: Long? = null) =
        ReaderRemoteTiming(clockMillis() - startedAt, ttfbMillis, response.code, bytes, bodyMillis)

    private fun imageRequest(url: String): Request = Request.Builder()
        .url(url)
        .get()
        .header("Accept", "image/webp,image/*,*/*;q=0.8")
        .header("X-Requested-With", "com.JMComic3.app")
        .header("User-Agent", DeviceWebViewUserAgent.currentOrChromeFallback())
        .header("Referer", REFERER)
        .build()

    private data class OpenedSelection(
        val candidate: PendingCandidate,
        val other: PendingCandidate,
        val result: Result<ReaderOpenedRemote>,
    )

    private inner class PendingCandidate(
        val url: String,
        val kind: ReaderRemoteCandidate,
        private val opened: AtomicReference<ReaderOpenedRemote?>,
        val headers: Deferred<Result<ReaderOpenedRemote>>,
    ) {
        suspend fun consume(
            result: Result<ReaderOpenedRemote>,
            shouldPreempt: () -> Boolean,
            sampleBodyTiming: Boolean = true,
            bytesRead: AtomicLong? = null,
        ): Result<ReaderRemoteAttempt> {
            val response = result.getOrElse { return Result.failure(it) }
            opened.set(null)
            return readOpened(response, shouldPreempt, sampleBodyTiming, bytesRead)
        }

        suspend fun discard(): Boolean {
            val active = !headers.isCompleted
            headers.cancel()
            val discarded = withContext(NonCancellable) {
                headers.join()
                opened.getAndSet(null)?.also { it.cancelAndClose() }
            }
            return active || discarded != null
        }
    }

    private class ReaderOpenedRemote(
        val url: String,
        val candidate: ReaderRemoteCandidate,
        val call: Call,
        val response: Response,
        private val permit: ReaderNetworkPermit,
        val ttfbMillis: Long,
        val startedAt: Long,
        val networkGeneration: Long,
    ) {
        private val closed = AtomicBoolean(false)

        fun cancelAndClose() {
            call.cancel()
            close()
        }

        fun close() {
            if (!closed.compareAndSet(false, true)) return
            try {
                response.close()
            } finally {
                permit.close()
            }
        }
    }

    private companion object {
        private const val PREEMPT_POLL_MILLIS = 12L
        private const val BODY_STALL_POLL_MILLIS = 200L
        private const val BODY_NO_PROGRESS_TIMEOUT_MILLIS = 4_500L
        // 保守晚高峰低速救援：连续 2.0s 低于 30KB/s 且剩余超过 96KB 时派单路救援抢跑，避免晚高峰多路互踩。
        private const val DEFAULT_BODY_STALL_GRACE_MILLIS = 2_000L
        private const val DEFAULT_BODY_STALL_MIN_BYTES_PER_SEC = 30L * 1024L
        private const val DEFAULT_BODY_STALL_MIN_REMAINING_BYTES = 96L * 1024L
        private const val REFERER = "https://18comic.vip"
    }
}
