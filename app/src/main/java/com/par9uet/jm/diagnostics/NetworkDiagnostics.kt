package com.par9uet.jm.diagnostics

import com.par9uet.jm.BuildConfig
import com.par9uet.jm.core.network.NetworkTestTrace
import com.par9uet.jm.image.JmImageHostHealthManager
import com.par9uet.jm.image.JmImageHostSnapshot
import com.par9uet.jm.image.JmImageProbeOutcome
import com.par9uet.jm.image.JmImageProbeSource
import com.par9uet.jm.network.DohManager
import com.par9uet.jm.network.EmbeddedApiEndpoint
import com.par9uet.jm.network.EmbeddedApiException
import com.par9uet.jm.network.EmbeddedApiFailureKind
import com.par9uet.jm.network.EmbeddedApiRoutes
import com.par9uet.jm.network.EmbeddedClientManager
import com.par9uet.jm.network.isAuthenticationFailure
import com.par9uet.jm.network.readEmbeddedFavoritePage
import io.github.jukomu.jmcomic.api.exception.JmComicException
import io.github.jukomu.jmcomic.api.exception.ResponseException
import io.github.jukomu.jmcomic.api.model.FavoriteQuery
import io.github.jukomu.jmcomic.core.constant.JmConstants
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.io.IOException
import java.time.Instant
import java.time.ZoneId

data class NetworkLineUi(val host: String, val detail: String)

data class ApiLinesUi(
    val active: String?,
    val preferred: String?,
    val manual: String?,
    val discovery: String,
    val lines: List<NetworkLineUi>,
)

data class ImageLinesUi(val preferred: String?, val lines: List<NetworkLineUi>)

internal data class NetworkDiagnosticReport(
    val checks: String,
    val images: ImageLinesUi,
    val favoriteCheck: String,
) {
    private val completedAt = Instant.now()
    val text: String
        get() = "Hitonsee ${BuildConfig.VERSION_NAME} · $completedAt\n收藏只读诊断 · $favoriteCheck\n$checks"
}

/** Coordinates the read-only diagnostic checks through the app's production transports. */
internal class NetworkDiagnostics(
    private val api: EmbeddedClientManager,
    private val images: JmImageHostHealthManager,
    private val dns: DohManager,
) {
    val apiLines = api.routeState.map { it.toUi(api.discoveryStatus) }
    val imageLines = images.preferredHost.map { imageSnapshot() }

    fun apiSnapshot(): ApiLinesUi = api.routeState.value.toUi(api.discoveryStatus)
    fun imageSnapshot(): ImageLinesUi = images.snapshot().toUi()

    fun chooseApiHost(host: String?) {
        api.setManualApiHost(host)
    }

    suspend fun testApi() {
        api.probeApiRoutes()
    }

    suspend fun testCdn(): ImageLinesUi = images.probeNow().toUi()

    suspend fun run(): NetworkDiagnosticReport = coroutineScope {
        val apiProbe = async { checkOrNull { api.probeApiRoutes().toUi(api.discoveryStatus) } }
        val cdnProbe = async { checkOrNull { testCdn() } }
        val dnsHost = api.selectedApiHost() ?: api.routeState.value.lines.firstOrNull()?.host
        val resolution = async(Dispatchers.IO) { checkOrNull { checkDns(dnsHost) } }
        val apiResult = apiProbe.await()
        val cdnResult = cdnProbe.await()
        val favoriteCheck = withContext(Dispatchers.IO) {
            checkOrNull {
                val host = api.selectedAuthenticatedApiHost(
                    endpoint = EmbeddedApiEndpoint.FAVORITES,
                    requireStoredSession = true,
                )
                val outcome = checkSession(host)
                val sessionRoute = reportHost(host)?.let { "已保存会话线路 $it" }
                listOfNotNull(fieldTime(System.currentTimeMillis()), outcome, sessionRoute).joinToString(" · ")
            }
        } ?: "检测未完成"
        val dnsResult = resolution.await() ?: "检测未完成"
        val apiSummary = apiResult?.let { reportHost(it.preferred) ?: "无公开优先线路" } ?: "检测未完成"
        val cdnSummary = cdnResult?.let { reportHost(it.preferred) ?: "无公开优先线路" } ?: "检测未完成"
        val report = buildString {
            appendLine("DNS · $dnsResult · ${reportHost(dnsHost) ?: "无公开线路"}")
            appendLine("DoH · ${if (dns.status.value.active) "运行中" else "未启用"}")
            appendLine("API 公开设置探测 · $apiSummary")
            appendLine("API 候选来源 · ${api.discoveryStatus.label()}")
            apiResult?.let { routes ->
                reportHost(routes.active)?.let { appendLine("最近 API 请求尝试 · $it") }
                reportHost(routes.manual)?.let { appendLine("手动优先线路 · $it") }
            }
            apiResult?.lines?.forEach { appendLine("${reportHost(it.host) ?: "线路地址已隐藏"} · ${it.detail}") }
            appendLine("图片 CDN 实际资源 · $cdnSummary")
            cdnResult?.lines?.forEach { appendLine("${reportHost(it.host) ?: "线路地址已隐藏"} · ${it.detail}") }
        }.trimEnd()
        NetworkDiagnosticReport(report, cdnResult ?: imageSnapshot(), favoriteCheck)
    }

    private suspend fun <T> checkOrNull(check: suspend () -> T): T? = try {
        check()
    } catch (error: CancellationException) {
        throw error
    } catch (_: Exception) {
        null
    }

    private fun checkDns(host: String?): String {
        if (host == null) return "无可解析线路"
        val start = System.nanoTime()
        return try {
            val count = dns.lookup(host).size
            if (count > 0) "通过 · ${(System.nanoTime() - start) / 1_000_000} ms · $count 个地址"
            else "无可用地址"
        } catch (_: IOException) {
            "解析失败"
        }
    }

    private fun checkSession(host: String?): String {
        if (host == null) {
            if (!api.hasStoredSessionOnKnownRoute()) return "已知线路未保存会话，跳过读取"
            val unavailable = api.unavailableAuthenticatedRoute(EmbeddedApiEndpoint.FAVORITES).description()
            return "已保存会话线路暂不可读 · $unavailable · 跳过读取"
        }
        if (!api.hasAuthenticatedSession(host)) return "当前域未保存会话，跳过读取"
        val start = System.nanoTime()
        val result = try {
            val fields = NetworkTestTrace.withFavoriteReadOnlyCheck {
                api.withAuthenticatedHost(host) {
                    val query = FavoriteQuery.Builder().folderId(0).page(1).build()
                    readEmbeddedFavoritePage(api.getClient(), query)
                }.fields
            }
            listOfNotNull(
                "第 1 页读取成功",
                "${(System.nanoTime() - start) / 1_000_000} ms",
                "服务端声明总数 ${fields.total}",
                "实际返回 ${fields.returned} 条",
                fields.reportedCount?.let { "服务端声明每页 $it" },
            ).joinToString(" · ")
        } catch (error: ResponseException) {
            val summary = if (error.isAuthenticationFailure()) "服务端拒绝会话" else "验证接口异常"
            val status = error.errorCode.takeIf { it in 100..599 }
            if (status == null) summary else "$summary · HTTP $status"
        } catch (error: EmbeddedApiException) {
            error.failure.description()
        } catch (error: JmComicException) {
            generateSequence<Throwable>(error) { it.cause }.take(12).filterIsInstance<EmbeddedApiException>()
                .firstOrNull()?.failure?.description() ?: "验证接口不可用"
        }
        return "当前域存在已保存会话 · $result"
    }
}

private fun EmbeddedApiRoutes.toUi(discoveryStatus: EmbeddedClientManager.DiscoveryStatus): ApiLinesUi = ApiLinesUi(
    active = currentHost,
    preferred = preferredHost,
    manual = manualHost,
    discovery = discoveryStatus.label(),
    lines = lines.map { line ->
        val status = when {
            line.retryAfter > System.currentTimeMillis() -> "冷却中"
            line.lastFailure?.kind == EmbeddedApiFailureKind.EMPTY_IMAGES -> "曾返回空图片列表"
            line.lastFailure != null -> line.lastFailure.description()
            line.lastSuccessAt != null -> "业务响应有效"
            else -> "待检测"
        }
        val source = if (line.host in JmConstants.DEFAULT_API_DOMAINS) "收录于 SDK 默认表" else "SDK 运行时新增"
        val endpointFailures = line.endpointFailures.entries.map { (endpoint, failure) ->
            val cooldown = if (failure.retryAfter > System.currentTimeMillis()) " · 冷却中" else ""
            "${endpointLabel(endpoint)} ${failure.failure.description()}$cooldown"
        }
        NetworkLineUi(line.host, (listOfNotNull(
            source,
            status,
            line.latencyMs?.let { "$it ms" },
            line.lastSuccessAt?.let { "成功 ${Instant.ofEpochMilli(it)}" },
            line.failures.takeIf { it > 0 }?.let { "连续失败 $it" },
            line.lastFailure?.takeIf { line.retryAfter > System.currentTimeMillis() }?.description(),
        ) + endpointFailures).joinToString(" · "))
    },
)

private fun EmbeddedClientManager.DiscoveryStatus.label(): String = when (this) {
    EmbeddedClientManager.DiscoveryStatus.SDK_DEFAULTS -> "SDK 默认候选"
    EmbeddedClientManager.DiscoveryStatus.SDK_READY -> "SDK 初始化完成，候选与默认表一致"
    EmbeddedClientManager.DiscoveryStatus.DYNAMIC_LIST -> "SDK 动态配置候选"
}

private fun endpointLabel(endpoint: EmbeddedApiEndpoint): String = when (endpoint) {
    EmbeddedApiEndpoint.LOGIN -> "登录接口"
    EmbeddedApiEndpoint.FAVORITES -> "收藏接口"
    EmbeddedApiEndpoint.COMMENTS -> "评论接口"
    EmbeddedApiEndpoint.ALBUM -> "漫画详情接口"
    EmbeddedApiEndpoint.TRACKING -> "订阅列表接口"
    EmbeddedApiEndpoint.CHAPTER -> "章节列表接口"
    EmbeddedApiEndpoint.SETTINGS -> "公开设置接口"
}

private fun JmImageHostSnapshot.toUi(): ImageLinesUi = ImageLinesUi(
    preferred = preferredHost,
    lines = hosts.map { host ->
        val status = when (probeOutcomes[host]) {
            JmImageProbeOutcome.IMAGE -> "图片样本有效"
            JmImageProbeOutcome.RESOURCE_UNAVAILABLE -> "样本资源不可用"
            JmImageProbeOutcome.RANGE_UNSUPPORTED -> "样本不支持部分读取"
            JmImageProbeOutcome.INVALID_CONTENT -> "样本返回非图片"
            JmImageProbeOutcome.HOST_FAILURE -> "线路传输失败"
            null -> if (host in failedHosts) "冷却中" else "待检测图片样本"
        }
        val source = when (probeSources[host]) {
            JmImageProbeSource.RECENT_READER_IMAGE -> "近期阅读图片样本"
            JmImageProbeSource.PUBLIC_COVER -> "公共封面样本"
            null -> null
        }
        NetworkLineUi(host, listOfNotNull(
            status,
            source,
            latencyMillis[host]?.let { "$it ms TTFB" },
            recentReaderSuccessMillis[host]?.let { "阅读已通过 ${Instant.ofEpochMilli(it)}" },
        ).joinToString(" · "))
    },
)

/** Treat diagnostics host values as untrusted and retain only DNS-style names. */
internal fun reportHost(rawHost: String?): String? = rawHost
    ?.lowercase()
    ?.takeIf { it.length <= 253 && reportHostPattern.matches(it) }
    ?.takeUnless { it.endsWith(".local") || it.endsWith(".lan") || it.endsWith(".internal") }

private val reportHostPattern = Regex(
    "(?:[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\\.)+[a-z](?:[a-z0-9-]{0,61}[a-z0-9])?",
)

internal fun fieldTime(millis: Long): String = Instant.ofEpochMilli(millis)
    .atZone(ZoneId.systemDefault()).toOffsetDateTime().toString()
