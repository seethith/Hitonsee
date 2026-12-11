package com.par9uet.jm.favorites.data

import com.par9uet.jm.core.SessionRecoveryException
import com.par9uet.jm.core.model.LOCAL_MODE_UNAVAILABLE_MESSAGE
import com.par9uet.jm.core.network.AuthenticatedSessionRequiredException
import com.par9uet.jm.core.network.FavoriteSnapshotIncompleteReason
import com.par9uet.jm.core.network.LocalModeUnavailableException
import com.par9uet.jm.core.network.NetWorkResult
import com.par9uet.jm.core.network.NetworkErrorKind
import com.par9uet.jm.core.network.SafeNetworkFailure
import com.par9uet.jm.core.network.isFormBodyNullParameter
import io.github.jukomu.jmcomic.api.exception.NetworkException
import io.github.jukomu.jmcomic.api.exception.ParseResponseException
import io.github.jukomu.jmcomic.api.exception.ResponseException
import kotlinx.coroutines.CancellationException
import java.io.IOException
import java.net.SocketTimeoutException

internal class IncompleteFavoriteSnapshotException(
    val reason: FavoriteSnapshotIncompleteReason,
    val page: Int? = null,
    val expectedTotal: Int? = null,
    val reportedTotal: Int? = null,
    val partialItems: List<FavoriteRemoteItem> = emptyList(),
    val hasVerifiedAllItems: Boolean = false,
) : IOException("收藏分页数据不完整") {
    fun withPartialItems(items: List<FavoriteRemoteItem>, hasVerifiedAllItems: Boolean = this.hasVerifiedAllItems) =
        IncompleteFavoriteSnapshotException(reason, page, expectedTotal, reportedTotal, items, hasVerifiedAllItems)
}

/** Capture exception types and known protocol codes without copying server response text. */
internal fun Throwable.causeChainText(maxDepth: Int = 8): String =
    generateSequence(this) { it.cause }.take(maxDepth).joinToString(" <- ") { error ->
        val detail = when (error) {
            is IncompleteFavoriteSnapshotException -> listOfNotNull(
                error.reason.name,
                error.page?.let { "page=$it" },
                error.expectedTotal?.let { "expected=$it" },
                error.reportedTotal?.let { "reported=$it" },
                "partial=" + error.partialItems.size,
            ).joinToString(" ")
            is SafeNetworkFailure -> error.publicDescription
            is ResponseException -> "HTTP ${error.errorCode}"
            else -> null
        }
        listOfNotNull(error.javaClass.simpleName, detail).joinToString(" ")
    }

internal fun Throwable.toFavoriteSyncError(): NetWorkResult.Error {
    val causes = generateSequence(this) { it.cause }.take(16).toList()
    causes.filterIsInstance<CancellationException>().firstOrNull()?.let { throw it }
    // Preserve a structured recovery failure over the original host's stale 401.
    causes.filterIsInstance<SessionRecoveryException>().firstOrNull()?.let { return it.error }
    val response = causes.filterIsInstance<ResponseException>().firstOrNull()
    val safe = causes.filterIsInstance<SafeNetworkFailure>().firstOrNull()
    val status = safe?.statusCode ?: response?.errorCode
    val kind: NetworkErrorKind
    val message: String
    when {
        causes.any { it is LocalModeUnavailableException } -> {
            kind = NetworkErrorKind.Unknown
            message = LOCAL_MODE_UNAVAILABLE_MESSAGE
        }
        causes.any { it is AuthenticatedSessionRequiredException } || response?.errorCode == 401 -> {
            kind = NetworkErrorKind.Authentication
            message = "当前收藏线路需要验证会话"
        }
        causes.any { it is IncompleteFavoriteSnapshotException } -> {
            kind = NetworkErrorKind.Parsing
            message = "收藏分页数据不完整，已保留本地收藏，请稍后刷新"
        }
        causes.any { it is ParseResponseException } -> {
            kind = NetworkErrorKind.Parsing
            message = "收藏同步响应解析失败，请稍后重试"
        }
        response != null || safe?.statusCode != null -> {
            kind = NetworkErrorKind.Server
            val detail = safe?.publicDescription ?: status?.let { "HTTP $it" }
            message = detail?.let { "收藏接口暂时不可用（$it）" } ?: "收藏接口暂时不可用"
        }
        causes.any { it is NetworkException || it is IOException } -> {
            kind = NetworkErrorKind.Network
            val detail = safe?.publicDescription ?: if (causes.any { it is SocketTimeoutException }) "连接超时" else null
            message = if (detail == null) "网络连接失败，请检查网络后重试" else "网络连接失败，请稍后重试（$detail）"
        }
        else -> {
            kind = NetworkErrorKind.Unknown
            message = if (isFormBodyNullParameter()) "请求构造失败，已保留登录状态，请稍后重试"
            else "收藏同步失败，请稍后重试"
        }
    }
    return NetWorkResult.Error(message, status ?: -1, kind = kind, cause = this)
}
