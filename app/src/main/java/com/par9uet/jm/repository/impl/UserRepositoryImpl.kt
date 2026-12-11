package com.par9uet.jm.repository.impl

import com.par9uet.jm.core.BaseRepository
import com.par9uet.jm.data.comic.mapper.toComicList
import com.par9uet.jm.data.comic.mapper.toCommentPage
import com.par9uet.jm.data.models.ActionResult
import com.par9uet.jm.data.models.Comic
import com.par9uet.jm.data.models.CommentPage
import com.par9uet.jm.network.AuthenticatedEmbeddedClient
import com.par9uet.jm.network.EmbeddedClientManager
import com.par9uet.jm.network.EmbeddedLoginRouteUnavailableException
import com.par9uet.jm.session.CandidateSession
import com.par9uet.jm.session.LoginSessionGate
import com.par9uet.jm.session.UserRepository
import com.par9uet.jm.core.model.SignInData
import com.par9uet.jm.core.network.AuthFailure
import com.par9uet.jm.core.network.AuthAttemptOrigin
import com.par9uet.jm.utils.log
import com.par9uet.jm.utils.logError
import com.par9uet.jm.retrofit.model.LoginResponse
import com.par9uet.jm.core.network.NetWorkResult
import com.par9uet.jm.core.network.NetworkErrorKind
import com.par9uet.jm.core.network.map
import com.par9uet.jm.retrofit.model.UserHistoryComicListResponse
import com.par9uet.jm.retrofit.model.UserHistoryCommentListResponse
import io.github.jukomu.jmcomic.api.exception.NetworkException
import io.github.jukomu.jmcomic.api.model.ForumQuery
import io.github.jukomu.jmcomic.api.model.JmAlbumMeta
import io.github.jukomu.jmcomic.api.model.JmCategoryMeta
import io.github.jukomu.jmcomic.api.model.JmComment
import io.github.jukomu.jmcomic.api.model.JmDailyCheckInStatus
import io.github.jukomu.jmcomic.api.model.JmUserInfo
import kotlinx.coroutines.CancellationException
import com.par9uet.jm.core.concurrent.backgroundIoDispatcher
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

class UserRepositoryImpl(
    private val embeddedClientManager: EmbeddedClientManager,
    private val authenticatedEmbeddedClient: AuthenticatedEmbeddedClient,
) : BaseRepository(), UserRepository {
    override suspend fun login(username: String, password: String): NetWorkResult<CandidateSession> =
        authenticateCandidate(username, password, AuthAttemptOrigin.MANUAL)

    override suspend fun verifyLogin(
        username: String,
        password: String,
        origin: AuthAttemptOrigin,
    ): NetWorkResult<CandidateSession> = authenticateCandidate(username, password, origin)

    override suspend fun verifyLoginOnHost(
        username: String,
        password: String,
        origin: AuthAttemptOrigin,
        host: String,
    ): NetWorkResult<CandidateSession> = authenticateCandidate(username, password, origin, host)

    /**
     * 只读的鉴权探针：`GET /favorite?page=1`。
     *
     * 选这个端点的理由：它的 401 语义已经被 [AuthenticatedEmbeddedClient] +
     * `recoverExpiredSession` 在收藏同步链路里验证过，不会出现「匿名也能 200」的假阳性
     * （相比之下 `notifications/unreadCount`、`useredit/<uid>` 这类接口可能对匿名也返回数据，
     * 拿来做探针会永远判定"会话有效"）。
     *
     * 结果只用于判定，不落任何本地状态；返回的 payload 直接丢弃。
     */
    override suspend fun probeActiveSession(): NetWorkResult<Unit> =
        safeEmbeddedCall<Unit>("校验登录状态失败") {
            authenticatedEmbeddedClient.probeSession()
        }

    private suspend fun authenticateCandidate(
        username: String,
        password: String,
        origin: AuthAttemptOrigin,
        host: String? = null,
    ): NetWorkResult<CandidateSession> {
        return withContext(backgroundIoDispatcher()) {
            try {
                // Authentication always runs in an isolated client. Only the generation-checked
                // commit in UserManager promotes these cookies to the shared session.
                when (val result = embeddedClientManager.verifyCandidate(username, password, origin, host)) {
                    is EmbeddedClientManager.EmbeddedLoginResult.Success -> {
                        val candidate = CandidateSession(
                            loginResponse = result.userInfo.toLoginResponse(),
                            embeddedCookies = result.sessionCookies,
                            jwtToken = result.jwtToken,
                            verifiedNetworkGeneration = result.networkGeneration,
                            verifiedClientSessionGeneration = result.clientSessionGeneration,
                        )
                        log(
                            LoginSessionGate.TAG,
                            "authenticateCandidate SUCCESS origin=$origin host=$host",
                        )
                        LoginSessionGate.validateCandidate(candidate)?.let { gateError ->
                            logError(LoginSessionGate.TAG, "authenticateCandidate gate failed: ${gateError.message}")
                            return@withContext gateError
                        }
                        NetWorkResult.Success(candidate)
                    }

                    is EmbeddedClientManager.EmbeddedLoginResult.Failure -> {
                        val exception = result.exception
                        logError(
                            LoginSessionGate.TAG,
                            "authenticateCandidate FAILURE origin=$origin businessCode=${result.businessCode} " +
                                "httpCode=${exception.errorCode}",
                        )
                        val failure = result.classifyAuthFailure()
                        val httpCode = exception.errorCode.takeIf { it in 100..599 }
                        val businessCode = result.businessCode?.takeIf { httpCode == 401 || (httpCode != null && httpCode in 200..299) }
                        val message = when {
                            failure == AuthFailure.InvalidCredentials -> "服务器拒绝账号或密码，请检查后重试"
                            httpCode == 404 -> "当前线路的登录接口不可用，请重试以重新选择线路（HTTP 404）"
                            httpCode != null && httpCode !in 200..299 -> "登录接口请求失败（HTTP $httpCode）"
                            businessCode != null && businessCode != 200 -> "登录接口拒绝请求（业务状态 $businessCode）"
                            else -> "登录接口返回异常，请稍后重试"
                        }
                        val kind = when (failure) {
                            AuthFailure.InvalidCredentials -> NetworkErrorKind.Authentication
                            AuthFailure.TemporaryFailure -> NetworkErrorKind.Network
                            else -> NetworkErrorKind.Server
                        }
                        val error = NetWorkResult.Error(message, authFailure = failure, kind = kind)
                        (businessCode?.takeIf { it != 200 } ?: httpCode)?.let { error.copy(code = it) } ?: error
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: EmbeddedLoginRouteUnavailableException) {
                NetWorkResult.Error("未找到可验证的登录线路，请稍后重试或在网络设置重新测速",
                    authFailure = AuthFailure.TemporaryFailure, kind = NetworkErrorKind.Network)
            } catch (e: Exception) {
                logError(LoginSessionGate.TAG, "authenticateCandidate EXCEPTION origin=$origin type=${e.javaClass.simpleName}")
                NetWorkResult.Error(
                    message = "内置 API 登录请求失败，请稍后重试",
                    authFailure = e.classifyAuthFailure()
                )
            }
        }
    }

    /**
     * 把已验证的候选会话提升为活动会话。调用方（UserManager）已确认 generation 有效。
     * @return false 表示 cookie 未能写入活动会话，不得视为登录成功。
     */
    override fun activateVerifiedSession(verified: CandidateSession, identity: com.par9uet.jm.core.model.User): Boolean =
        activateVerifiedSession(verified, identity, preserveOtherHosts = true)

    override fun activateVerifiedSession(
        verified: CandidateSession,
        identity: com.par9uet.jm.core.model.User,
        preserveOtherHosts: Boolean,
    ): Boolean {
        val gateError = LoginSessionGate.validateCandidate(verified)
        if (gateError != null) {
            logError(LoginSessionGate.TAG, "activateVerifiedSession gate failed: ${gateError.message}")
            return false
        }
        return embeddedClientManager.activateCandidateSession(
            cookies = verified.embeddedCookies,
            jwtToken = verified.jwtToken,
            username = verified.loginResponse.username,
            identity = identity,
            preserveOtherHosts = preserveOtherHosts,
            expectedNetworkGeneration = verified.verifiedNetworkGeneration,
            expectedClientSessionGeneration = verified.verifiedClientSessionGeneration,
        )
    }

    override fun clearSession() {
        embeddedClientManager.clearSession()
    }

    private fun EmbeddedClientManager.EmbeddedLoginResult.Failure.classifyAuthFailure(): AuthFailure {
        return when {
            // This is the API JSON code captured before JmApiResponse consumed the body.
            businessCode == 401 && (exception.errorCode == 401 || exception.errorCode in 200..299) -> AuthFailure.InvalidCredentials
            // ResponseException.errorCode is the HTTP status in JMComic-Api-Java 1.1.8.
            exception.errorCode == 404 || exception.errorCode == 429 || exception.errorCode in 500..599 -> AuthFailure.TemporaryFailure
            exception.cause is NetworkException || exception.cause is IOException -> AuthFailure.TemporaryFailure
            else -> AuthFailure.Unknown
        }
    }

    private fun Exception.classifyAuthFailure(): AuthFailure {
        return when {
            this is NetworkException || cause is NetworkException -> AuthFailure.TemporaryFailure
            this is SocketTimeoutException || this is ConnectException || this is UnknownHostException -> AuthFailure.TemporaryFailure
            this is IOException || cause is IOException -> AuthFailure.TemporaryFailure
            cause is SocketTimeoutException || cause is ConnectException || cause is UnknownHostException -> AuthFailure.TemporaryFailure
            else -> AuthFailure.Unknown
        }
    }

    override suspend fun getHistoryComicList(): NetWorkResult<List<Comic>> {
        return safeEmbeddedCall("内置 API 获取历史漫画失败") {
            requireNotNull(
                authenticatedEmbeddedClient.withClient { client ->
                    UserHistoryComicListResponse(
                        list = client.getWatchHistory(1).map { it.toHistoryListItem() },
                    )
                }
            )
        }.map { it.toComicList() }
    }

    override suspend fun deleteHistoryComic(id: Int): NetWorkResult<Unit> {
        return safeEmbeddedCall<Unit>("删除历史记录失败") {
            authenticatedEmbeddedClient.withClient(replayAfterRejection = false) { client ->
                client.deleteWatchHistory(id.toString())
            }
        }
    }

    override suspend fun getHistoryCommentList(
        page: Int,
        userId: Int
    ): NetWorkResult<CommentPage> {
        return safeEmbeddedCall("内置 API 获取评论历史失败") {
            requireNotNull(
                authenticatedEmbeddedClient.withClient { client ->
                    val query = ForumQuery.user(userId.toString())
                        .page(page)
                        .build()
                    val commentList = client.getComments(query)
                    UserHistoryCommentListResponse(
                        list = commentList.list.map { it.toHistoryCommentListItem() },
                        total = commentList.total
                    )
                }
            )
        }.map { it.toCommentPage() }
    }

    override suspend fun getSignData(userId: Int): NetWorkResult<SignInData> {
        return safeEmbeddedCall("内置 API 获取签到数据失败") {
            requireNotNull(
                authenticatedEmbeddedClient.withClient { client ->
                    val status = client.getDailyCheckInStatus(userId.toString())
                    status.toSignInData()
                }
            )
        }
    }

    override suspend fun signIn(userId: Int, dailyId: Int): NetWorkResult<ActionResult> {
        return safeEmbeddedCall("内置 API 签到失败") {
            authenticatedEmbeddedClient.withClient(replayAfterRejection = false) { client ->
                client.doDailyCheckin(userId.toString(), dailyId.toString())
            }
            ActionResult(isSuccess = true, message = "签到成功")
        }
    }

    private fun JmComment.toHistoryCommentListItem(): UserHistoryCommentListResponse.ListItem {
        return UserHistoryCommentListResponse.ListItem(
            AID = aid(),
            BID = bid(),
            CID = commentId(),
            UID = userId(),
            username = username(),
            nickname = nickname(),
            likes = likes().toString(),
            gender = gender(),
            update_at = updateAt(),
            addtime = postDate(),
            parent_CID = parentCommentId(),
            name = name(),
            content = content(),
            photo = photo() ?: "",
            spoiler = spoiler().toString(),
            replys = replys()?.map { it.toHistoryCommentListItem() }
        )
    }

    private fun JmAlbumMeta.toHistoryListItem(): UserHistoryComicListResponse.ListItem {
        return UserHistoryComicListResponse.ListItem(
            id = id().orEmpty(),
            author = authors().orEmpty().firstOrNull().orEmpty(),
            description = description(),
            name = title().orEmpty(),
            image = image().orEmpty(),
            category = category().toHistoryCategory(),
            category_sub = subCategory().toHistoryCategory()
        )
    }

    private fun JmCategoryMeta?.toHistoryCategory(): UserHistoryComicListResponse.ListItem.Category {
        return UserHistoryComicListResponse.ListItem.Category(
            id = this?.id(),
            title = this?.title()
        )
    }

    private fun JmUserInfo.toLoginResponse(): LoginResponse {
        return LoginResponse(
            uid = uid.toIntOrNull() ?: 0,
            username = username,
            email = email,
            photo = avatarUrl,
            coin = coin.toString(),
            album_favorites = albumFavorites,
            level_name = levelName,
            level = level,
            nextLevelExp = nextLevelExp.toInt(),
            exp = currentExp.toInt(),
            expPercent = expPercent,
            album_favorites_max = maxAlbumFavorites,
        )
    }

    /** 内置 API 的签到状态直接映射成 `core.model.SignInData`，避免映射规则分两处维护。 */
    private fun JmDailyCheckInStatus.toSignInData(): SignInData {
        return SignInData(
            dailyId = dailyId,
            threeDaysCoin = threeDaysCoin.toIntOrNull() ?: 0,
            threeDaysExp = threeDaysExp.toIntOrNull() ?: 0,
            sevenDaysCoin = sevenDaysCoin.toIntOrNull() ?: 0,
            sevenDaysExp = sevenDaysExp.toIntOrNull() ?: 0,
            eventName = eventName,
            currentProgress = currentProgress,
            dateMap = record.flatten()
                .map { item ->
                    SignInData.SignInDataDateMapValue(
                        isSign = item.signed ?: false,
                        hasExtraBonus = item.bonus,
                    )
                }
                .foldIndexed(mutableMapOf<Int, SignInData.SignInDataDateMapValue>()) { index, acc, item ->
                    acc[index + 1] = item
                    acc
                },
        )
    }
}
