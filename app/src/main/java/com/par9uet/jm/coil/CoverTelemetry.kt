package com.par9uet.jm.coil

import coil.decode.DataSource
import com.par9uet.jm.BuildConfig
import com.par9uet.jm.core.network.NetworkTestOperation
import com.par9uet.jm.core.network.NetworkTestOutcome
import com.par9uet.jm.core.network.NetworkTestTrace
import java.io.IOException
import java.io.InterruptedIOException
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException
import kotlinx.coroutines.CancellationException
import okhttp3.Call
import okhttp3.EventListener
import okhttp3.Response

internal fun coverElapsedMillis(startedAtNanos: Long): Long =
    TimeUnit.NANOSECONDS.toMillis((System.nanoTime() - startedAtNanos).coerceAtLeast(0L))

internal fun DataSource.coverTraceOutcome(): NetworkTestOutcome = when (this) {
    DataSource.MEMORY, DataSource.MEMORY_CACHE -> NetworkTestOutcome.MEMORY_CACHE
    DataSource.DISK -> NetworkTestOutcome.DISK_CACHE
    DataSource.NETWORK -> NetworkTestOutcome.SUCCESS
}

internal inline fun <T> traceCoverStage(
    operation: NetworkTestOperation,
    host: String?,
    waitingSinceNanos: Long,
    outcomeFor: (T) -> NetworkTestOutcome,
    block: () -> T,
): T {
    if (!BuildConfig.DEBUG) return block()
    val startedAt = System.nanoTime()
    val queueMillis = TimeUnit.NANOSECONDS.toMillis(startedAt - waitingSinceNanos)
    return try {
        block().also { result ->
            NetworkTestTrace.record(operation, outcomeFor(result), host,
                durationMs = coverElapsedMillis(startedAt), queueMs = queueMillis)
        }
    } catch (error: Exception) {
        NetworkTestTrace.record(operation, error.coverTraceOutcome(), host,
            httpStatus = (error as? coil.network.HttpException)?.response?.code,
            durationMs = coverElapsedMillis(startedAt), queueMs = queueMillis)
        throw error
    }
}

private fun Exception.coverTraceOutcome(): NetworkTestOutcome = when (this) {
    is CancellationException -> NetworkTestOutcome.CANCELLED
    is CoverHostCoolingException -> NetworkTestOutcome.COOLDOWN
    is coil.network.HttpException -> NetworkTestOutcome.HTTP_ERROR
    is UnknownHostException -> NetworkTestOutcome.DNS_ERROR
    is SSLException -> NetworkTestOutcome.TLS_ERROR
    is InterruptedIOException -> NetworkTestOutcome.TIMEOUT
    is IOException -> NetworkTestOutcome.TRANSPORT_ERROR
    else -> NetworkTestOutcome.INVALID_RESPONSE
}

/** A separate HTTP observation. Request paths and query strings never enter diagnostics. */
internal class CoverNetworkTiming : EventListener() {
    private var startedAt = 0L
    private var headersAt = 0L
    private var bodyStartedAt = 0L
    private var downloadMillis: Long? = null
    private var status: Int? = null
    private var bytes: Long? = null

    override fun callStart(call: Call) {
        startedAt = System.nanoTime()
    }

    override fun responseHeadersEnd(call: Call, response: Response) {
        headersAt = System.nanoTime()
        status = response.code
    }

    override fun responseBodyStart(call: Call) {
        bodyStartedAt = System.nanoTime()
    }

    override fun responseBodyEnd(call: Call, byteCount: Long) {
        bytes = byteCount
        if (bodyStartedAt != 0L) downloadMillis = coverElapsedMillis(bodyStartedAt)
    }

    override fun callEnd(call: Call) {
        val code = status ?: return
        record(call, if (code >= 400) NetworkTestOutcome.HTTP_ERROR else NetworkTestOutcome.SUCCESS)
    }

    override fun callFailed(call: Call, ioe: IOException) {
        val outcome = if (call.isCanceled() && ioe !is InterruptedIOException) NetworkTestOutcome.CANCELLED
        else ioe.coverTraceOutcome()
        record(call, outcome)
    }

    private fun record(call: Call, outcome: NetworkTestOutcome) {
        NetworkTestTrace.record(
            NetworkTestOperation.COVER_NETWORK,
            outcome,
            host = call.request().url.host,
            httpStatus = status,
            durationMs = coverElapsedMillis(startedAt),
            ttfbMs = headersAt.takeIf { it > 0L }?.let { TimeUnit.NANOSECONDS.toMillis(it - startedAt) },
            downloadMs = downloadMillis,
            bytes = bytes,
        )
    }
}
