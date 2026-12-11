package com.par9uet.jm.core.network

/** Thrown when an authenticated request runs without a usable login session. */
open class AuthenticatedSessionRequiredException(
    message: String = "请先登录",
    cause: Throwable? = null,
) : IllegalStateException(message, cause)

/** Describes a route's missing or rejected session without keeping server response text. */
internal class RoutedSessionRequiredException(
    val host: String,
    val requestSent: Boolean,
    val replayAllowed: Boolean,
) : AuthenticatedSessionRequiredException(
    if (requestSent) "服务端未接受当前线路的登录会话" else "当前线路没有已验证的会话，请手动登录",
)

internal val NetWorkResult.Error.sessionRouteRejection: RoutedSessionRequiredException?
    get() = generateSequence(cause) { it.cause }.take(12)
        .filterIsInstance<RoutedSessionRequiredException>().firstOrNull()
