package com.par9uet.jm.reader.coordinator

import com.par9uet.jm.core.network.NetworkTestOperation
import com.par9uet.jm.core.network.NetworkTestOutcome
import com.par9uet.jm.core.network.NetworkTestTrace
import com.par9uet.jm.image.ImageHostFailureKind
import com.par9uet.jm.image.classifyImageHostFailure
import com.par9uet.jm.reader.ReaderImageException
import com.par9uet.jm.reader.ReaderImageHostManager
import com.par9uet.jm.reader.ReaderRemoteCandidate
import com.par9uet.jm.reader.ReaderRemoteObserver
import com.par9uet.jm.reader.ReaderRemoteTiming
import java.io.IOException
import java.io.InterruptedIOException
import java.net.UnknownHostException
import javax.net.ssl.SSLException
import okhttp3.HttpUrl

/** L2 maps remote events into shared host-health state for CDN selection. */
internal class ReaderRemoteTelemetry(
    private val imageHostManager: ReaderImageHostManager,
) : ReaderRemoteObserver {
    override fun onImageValidated(url: HttpUrl) {
        imageHostManager.recordValidatedImage(url)
    }

    override fun onRequestCompleted(
        url: String,
        candidate: ReaderRemoteCandidate,
        timing: ReaderRemoteTiming,
        error: Throwable?,
    ) {
        NetworkTestTrace.record(
            NetworkTestOperation.READER_FETCH,
            error.readerFetchOutcome(),
            host = imageHostManager.knownHost(url),
            httpStatus = timing.httpCode,
            durationMs = timing.durationMillis,
            ttfbMs = timing.ttfbMillis,
            downloadMs = timing.bodyMillis,
            bytes = timing.bytes,
        )
        if (error == null) {
            timing.ttfbMillis?.let { ttfb ->
                imageHostManager.recordLatencySample(url, ttfb, timing.bodyMillis, timing.bytes)
            }
        } else {
            recordFailure(url, error)
        }
    }

    private fun recordFailure(url: String, error: Throwable) {
        // Resource failures stay local to this page; only network/host failures cool a CDN.
        val failureKind = when {
            error is ReaderImageException && error.httpCode == null ->
                ImageHostFailureKind.RESOURCE_FAILURE
            else -> classifyImageHostFailure(
                error,
                httpCodeHint = (error as? ReaderImageException)?.httpCode,
            )
        }
        if (failureKind == ImageHostFailureKind.HOST_FAILURE) {
            imageHostManager.recordHostFailure(url)
        }
    }
}

private fun Throwable?.readerFetchOutcome(): NetworkTestOutcome = when (this) {
    null -> NetworkTestOutcome.SUCCESS
    is ReaderImageException -> when {
        emptyResponse -> NetworkTestOutcome.EMPTY_CONTENT
        httpCode != null -> NetworkTestOutcome.HTTP_ERROR
        else -> NetworkTestOutcome.INVALID_RESPONSE
    }
    is UnknownHostException -> NetworkTestOutcome.DNS_ERROR
    is SSLException -> NetworkTestOutcome.TLS_ERROR
    is InterruptedIOException -> NetworkTestOutcome.TIMEOUT
    is IOException -> NetworkTestOutcome.TRANSPORT_ERROR
    else -> NetworkTestOutcome.INVALID_RESPONSE
}
