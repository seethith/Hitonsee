package com.par9uet.jm.core.network

import kotlinx.coroutines.ensureActive
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.coroutineContext

/** Tracks route results until the outer account request releases its session lock. */
internal class BoundAuthenticatedRequest(
    val checkRoute: (String) -> Unit,
) : AbstractCoroutineContextElement(Key) {
    object Key : CoroutineContext.Key<BoundAuthenticatedRequest>

    private val successfulHosts = ConcurrentHashMap.newKeySet<String>()
    private val mutationStarted = AtomicBoolean(false)

    fun recordSuccess(host: String) { successfulHosts.add(host) }

    fun hostsWithSuccess(): Set<String> = successfulHosts.toSet()

    fun recordMutationStarted() { mutationStarted.set(true) }

    fun hasStartedMutation(): Boolean = mutationStarted.get()
}

/** Recover outside the bound remote gate, then retry only when the original call is safe to replay. */
suspend fun <T> withAuthenticationRecovery(
    isCurrent: () -> Boolean,
    recover: suspend (NetWorkResult.Error) -> NetWorkResult<Unit>?,
    canReplay: (NetWorkResult.Error) -> Boolean = { it.sessionRouteRejection?.replayAllowed != false },
    request: suspend () -> NetWorkResult<T>,
): NetWorkResult<T> {
    val result = request()
    coroutineContext.ensureActive()
    if (result !is NetWorkResult.Error || result.kind != NetworkErrorKind.Authentication ||
        result.sessionRouteRejection?.requestSent == false || !isCurrent()
    ) {
        return result
    }
    val recovery = recover(result)
    coroutineContext.ensureActive()
    return when (recovery) {
        is NetWorkResult.Success -> if (isCurrent() && canReplay(result)) request() else result
        is NetWorkResult.Error -> recovery
        null -> result
    }
}
