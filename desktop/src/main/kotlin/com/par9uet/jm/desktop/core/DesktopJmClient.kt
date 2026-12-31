package com.par9uet.jm.desktop.core

import com.google.gson.JsonParser
import com.par9uet.jm.core.model.User
import com.par9uet.jm.core.network.OfficialApiSignature
import com.par9uet.jm.data.models.Comic
import com.par9uet.jm.data.models.ComicChapter
import com.par9uet.jm.data.models.Comment
import com.par9uet.jm.data.models.isJmPlaceholderComic
import com.par9uet.jm.image.JM_IMAGE_HOSTS
import com.par9uet.jm.image.normalizeJmImageHost
import com.par9uet.jm.network.EXCLUDED_API_DOMAINS
import com.par9uet.jm.network.SHELF_VERIFIED_API_DOMAINS
import io.github.jukomu.jmcomic.api.enums.Category
import io.github.jukomu.jmcomic.api.enums.ClientType
import io.github.jukomu.jmcomic.api.enums.FavoriteFolderType
import io.github.jukomu.jmcomic.api.enums.OrderBy
import io.github.jukomu.jmcomic.api.enums.TimeOption
import io.github.jukomu.jmcomic.api.model.FavoriteQuery
import io.github.jukomu.jmcomic.api.model.ForumQuery
import io.github.jukomu.jmcomic.api.model.JmAlbum
import io.github.jukomu.jmcomic.api.model.JmAlbumMeta
import io.github.jukomu.jmcomic.api.model.JmComment
import io.github.jukomu.jmcomic.api.model.JmImage
import io.github.jukomu.jmcomic.api.model.JmPromoteCategory
import io.github.jukomu.jmcomic.api.model.JmUserInfo
import io.github.jukomu.jmcomic.api.model.SearchQuery
import io.github.jukomu.jmcomic.core.client.impl.JmApiClient
import io.github.jukomu.jmcomic.core.config.JmConfiguration
import io.github.jukomu.jmcomic.core.constant.JmConstants
import io.github.jukomu.jmcomic.core.net.OkHttpBuilder
import io.github.jukomu.jmcomic.core.net.interceptor.RetryAndDomainRedirectInterceptor
import io.github.jukomu.jmcomic.core.net.model.JmApiResponse
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.Interceptor
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.jsoup.Jsoup
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ProxySelector
import java.net.SocketAddress
import java.net.URI
import java.time.Duration
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.system.measureTimeMillis

data class DesktopPromoteSection(
    val id: String,
    val title: String,
    val raw: JmPromoteCategory,
    val initialComics: List<Comic>,
)

data class DesktopPagedComics(
    val comics: List<Comic>,
    val currentPage: Int,
    val totalPages: Int,
    val totalItems: Int,
)

data class DesktopChapterPage(
    val photoId: Long,
    val scrambleId: Long,
    val filename: String,
    val urlPath: String,
    val rawUrl: String,
)

data class DesktopChapterData(
    val chapterId: Int,
    val albumId: Int,
    val title: String,
    val pages: List<DesktopChapterPage>,
)

data class DesktopFavoriteResult(
    val comics: List<Comic>,
    val folders: Map<String, String>,
    val currentPage: Int,
    val totalPages: Int,
    val totalItems: Int,
)

data class DesktopNotificationItem(
    val id: String,
    val title: String,
    val content: String,
    val time: String,
    val unread: Boolean,
)

data class DesktopSignInDay(
    val dayNumber: Int,
    val date: String,
    val signed: Boolean,
    val bonus: Boolean,
)

data class DesktopSignInDetail(
    val dailyId: Int,
    val eventName: String,
    val progress: String,
    val rewardSummary: String,
    val days: List<DesktopSignInDay>,
)

data class DesktopWeeklyPeriod(
    val id: String,
    val title: String,
    val time: String,
)

data class DesktopWeeklyType(
    val id: String,
    val title: String,
)

data class DesktopWeeklyMeta(
    val periods: List<DesktopWeeklyPeriod>,
    val types: List<DesktopWeeklyType>,
)

data class DesktopDinnerSummary(
    val id: Int,
    val title: String,
    val coverUrl: String,
    val date: String,
)

data class DesktopDinnerBlock(
    val text: String? = null,
    val imageUrl: String? = null,
)

data class DesktopDinnerArticle(
    val id: Int,
    val title: String,
    val date: String,
    val blocks: List<DesktopDinnerBlock>,
    val linkedComicIds: List<Int>,
)

data class DesktopReleaseInfo(
    val tagName: String,
    val title: String,
    val notes: String,
    val htmlUrl: String,
)

data class DesktopDiagnosticLine(
    val host: String,
    val ok: Boolean,
    val latencyMs: Long,
    val detail: String,
)

private const val DESKTOP_MOBILE_UA =
    "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"

class DesktopJmClient(
    private val storage: DesktopStorage,
) {
    init {
        System.setProperty("java.net.useSystemProxies", "true")
    }

    val dohDns = DesktopDohDns { storage.settings.value }

    private val systemProxySelector: ProxySelector? = ProxySelector.getDefault()

    private data class CachedProxyEntry(
        val proxies: List<Proxy>,
        val expiresAtMs: Long,
    )

    // Cache system proxy lookups per (scheme, host) for 8s so Windows WinHTTP/WPAD auto-detect
    // never blocks every single cover/page image request!
    private val systemProxyCache = ConcurrentHashMap<String, CachedProxyEntry>()
    private val systemProxyLocks = ConcurrentHashMap<String, Any>()

    private fun resolveSystemProxyCached(uri: URI?): List<Proxy> {
        val selector = systemProxySelector
        if (uri == null || selector == null) return listOf(Proxy.NO_PROXY)
        val cacheKey = "${uri.scheme.orEmpty().lowercase()}://${uri.host.orEmpty().lowercase()}"
        val now = System.currentTimeMillis()
        systemProxyCache[cacheKey]?.let { entry ->
            if (entry.expiresAtMs > now) return entry.proxies
        }
        val lock = systemProxyLocks.computeIfAbsent(cacheKey) { Any() }
        return synchronized(lock) {
            val rechecked = System.currentTimeMillis()
            systemProxyCache[cacheKey]?.let { entry ->
                if (entry.expiresAtMs > rechecked) return@synchronized entry.proxies
            }
            val resolved = runCatching {
                selector.select(uri)
            }.getOrNull()?.takeIf { it.isNotEmpty() } ?: listOf(Proxy.NO_PROXY)
            systemProxyCache[cacheKey] = CachedProxyEntry(resolved, rechecked + 8_000L)
            resolved
        }
    }

    private val dynamicProxySelector = object : ProxySelector() {
        override fun select(uri: URI?): List<Proxy> {
            val s = storage.settings.value
            return when (s.proxyMode) {
                DesktopProxyMode.NONE -> resolveSystemProxyCached(uri)
                DesktopProxyMode.HTTP -> {
                    val host = s.proxyHost.trim()
                    if (host.isBlank() || s.proxyPort !in 1..65535) listOf(Proxy.NO_PROXY)
                    else listOf(Proxy(Proxy.Type.HTTP, InetSocketAddress(host, s.proxyPort)))
                }
                DesktopProxyMode.SOCKS -> {
                    val host = s.proxyHost.trim()
                    if (host.isBlank() || s.proxyPort !in 1..65535) listOf(Proxy.NO_PROXY)
                    else listOf(Proxy(Proxy.Type.SOCKS, InetSocketAddress(host, s.proxyPort)))
                }
            }
        }

        override fun connectFailed(uri: URI?, sa: SocketAddress?, ioe: IOException?) {
            DesktopLog.error("Proxy", "代理连接失败: $uri", ioe)
            systemProxyCache.clear()
        }
    }

    private val sharedConnectionPool = ConnectionPool(32, 5, TimeUnit.MINUTES)

    private val initialApiDomains: List<String> =
        (SHELF_VERIFIED_API_DOMAINS + JmConstants.DEFAULT_API_DOMAINS)
            .map { it.trim().lowercase() }
            .filter { it.isNotBlank() && it !in EXCLUDED_API_DOMAINS }
            .distinct()

    private val apiHostPenalties = ConcurrentHashMap<String, Long>()

    @Volatile
    private var preferredApiHost: String? = null

    @Volatile
    private var discoveredApiDomains: List<String> = initialApiDomains

    /** Active session AVS cookie value captured after login, injected across API failover hosts. */
    @Volatile
    internal var activeAvsCookie: String? = null

    private val _user = MutableStateFlow<User?>(null)
    val user: StateFlow<User?> = _user.asStateFlow()

    private val _imageHosts = MutableStateFlow(JM_IMAGE_HOSTS)
    val imageHosts: StateFlow<List<String>> = _imageHosts.asStateFlow()

    private val _activeApiHost = MutableStateFlow(initialApiDomains.firstOrNull().orEmpty())
    val activeApiHost: StateFlow<String> = _activeApiHost.asStateFlow()

    private fun currentCandidateApiHosts(): List<String> {
        val now = System.currentTimeMillis()
        val all = (listOfNotNull(preferredApiHost) + discoveredApiDomains + initialApiDomains)
            .filter { it.isNotBlank() && it !in EXCLUDED_API_DOMAINS }
            .distinct()
        val healthy = all.filter { (apiHostPenalties[it] ?: 0L) <= now }
        return if (healthy.isNotEmpty()) healthy + all.filterNot { it in healthy } else all
    }

    private fun isUsableApiResponse(code: Int): Boolean =
        code in 200..299 || code == 401 || code == 400

    private fun captureAvsFromResponse(response: Response) {
        val path = response.request.url.encodedPath
        val isAuthMutation = path.equals("/login", ignoreCase = true)
        if (!isAuthMutation && !activeAvsCookie.isNullOrBlank()) return
        response.headers("Set-Cookie").forEach { header ->
            val avs = header.substringBefore(';').trim()
            if (avs.startsWith("AVS=", ignoreCase = true) && avs.length > 4) {
                activeAvsCookie = avs.substringAfter('=')
            }
        }
    }

    private fun tryHedgedGet(
        original: Request,
        firstHost: String,
        secondHost: String,
        hedgeDelayMs: Long,
    ): Response? = runBlocking(Dispatchers.IO) {
        var call1: Call? = null
        var call2: Call? = null

        fun executeSingle(host: String, assignCall: (Call) -> Unit): Pair<String, Response?> {
            val rewritten = buildOfficialApiRequest(original, host)
            val t0 = System.currentTimeMillis()
            val call = rawApiHttpClient.newCall(rewritten)
            assignCall(call)
            return try {
                DesktopLog.info("HTTP", "-> ${rewritten.method} https://$host${rewritten.url.encodedPath}")
                val resp = call.execute()
                val dt = System.currentTimeMillis() - t0
                DesktopLog.info("HTTP", "<- ${resp.code} https://$host${rewritten.url.encodedPath} (${dt}ms)")
                captureAvsFromResponse(resp)
                if (isUsableApiResponse(resp.code)) {
                    host to resp
                } else {
                    val code = resp.code
                    resp.close()
                    DesktopLog.error("Routing", "API $host 返回 HTTP $code，尝试切换线路")
                    apiHostPenalties[host] = System.currentTimeMillis() + 45_000L
                    host to null
                }
            } catch (e: IOException) {
                // Only penalize genuine network errors, NOT our own cancellation of the slower hedged call!
                if (!call.isCanceled() && !Thread.currentThread().isInterrupted) {
                    DesktopLog.error("Routing", "API $host 连接异常，切换下一条线路", e)
                    apiHostPenalties[host] = System.currentTimeMillis() + 45_000L
                }
                host to null
            }
        }

        val firstJob = async(Dispatchers.IO) { executeSingle(firstHost) { call1 = it } }
        val secondJob = async(Dispatchers.IO) {
            delay(hedgeDelayMs)
            executeSingle(secondHost) { call2 = it }
        }
        try {
            val firstDone = select<Pair<Boolean, Pair<String, Response?>>> {
                firstJob.onAwait { true to it }
                secondJob.onAwait { false to it }
            }
            val (fromFirst, result) = firstDone
            if (result.second != null) {
                if (fromFirst) {
                    secondJob.cancel()
                    call2?.cancel()
                } else {
                    firstJob.cancel()
                    call1?.cancel()
                }
                preferredApiHost = result.first
                _activeApiHost.value = result.first
                apiHostPenalties.remove(result.first)
                result.second
            } else {
                val other = if (fromFirst) secondJob.await() else firstJob.await()
                if (other.second != null) {
                    preferredApiHost = other.first
                    _activeApiHost.value = other.first
                    apiHostPenalties.remove(other.first)
                }
                other.second
            }
        } catch (ce: CancellationException) {
            firstJob.cancel()
            secondJob.cancel()
            call1?.cancel()
            call2?.cancel()
            throw ce
        }
    }

    /**
     * Rewrites SDK's placeholder host (`jm-placeholder.domain.com`) to real healthy JM API hosts,
     * applies official v2.1.14 signature headers (preserving SDK's timestamp for AES decryption),
     * injects the active session AVS cookie across failover hosts, races idempotent GET requests
     * across top healthy API hosts so slow first-choice hosts never stall startup, and fails over cleanly.
     */
    private val apiRoutingInterceptor = Interceptor { chain ->
        val original = chain.request()
        val isPlaceholder = original.url.host.equals(JmConstants.PLACEHOLDER_HOST, ignoreCase = true)
        val hostsToTry = if (isPlaceholder) currentCandidateApiHosts() else listOf(original.url.host)
        var lastException: IOException? = null

        val remainingHosts = if (isPlaceholder && original.method == "GET" && hostsToTry.size >= 2) {
            val hedgeDelayMs = if (preferredApiHost == null) 900L else 1800L
            val raced = tryHedgedGet(original, hostsToTry[0], hostsToTry[1], hedgeDelayMs)
            if (raced != null) return@Interceptor raced
            hostsToTry.drop(2)
        } else {
            hostsToTry
        }

        for (host in remainingHosts) {
            val rewritten = buildOfficialApiRequest(original, host)
            val t0 = System.currentTimeMillis()
            try {
                DesktopLog.info("HTTP", "-> ${rewritten.method} https://$host${rewritten.url.encodedPath}")
                val response = chain.proceed(rewritten)
                val dt = System.currentTimeMillis() - t0
                DesktopLog.info("HTTP", "<- ${response.code} https://$host${rewritten.url.encodedPath} (${dt}ms)")
                captureAvsFromResponse(response)
                if (isUsableApiResponse(response.code)) {
                    if (isPlaceholder) {
                        preferredApiHost = host
                        _activeApiHost.value = host
                        apiHostPenalties.remove(host)
                    }
                    return@Interceptor response
                }
                val code = response.code
                response.close()
                DesktopLog.error("Routing", "API $host 返回 HTTP $code，尝试切换线路")
                apiHostPenalties[host] = System.currentTimeMillis() + 45_000L
                lastException = IOException("HTTP $code from $host")
                if (code == 500 || code == 502 || code == 503 || code == 429) {
                    runCatching { Thread.sleep(220L) }
                }
            } catch (e: IOException) {
                DesktopLog.error("Routing", "API $host 连接异常，切换下一条线路", e)
                apiHostPenalties[host] = System.currentTimeMillis() + 45_000L
                lastException = e
                if (!isPlaceholder) throw e
            }
        }
        throw lastException ?: IOException("所有 JM API 线路均不可达")
    }

    internal fun buildOfficialApiRequest(original: Request, targetHost: String): Request {
        val lang = storage.settings.value.contentLanguage
        val newUrl = original.url.newBuilder()
            .scheme("https")
            .host(targetHost)
            .build()

        val builder = original.newBuilder()
            .url(newUrl)
            .header("User-Agent", DESKTOP_MOBILE_UA)
            .header("Accept-Language", if (lang == "zh-TW") "zh-TW,zh;q=0.9" else "zh-CN,zh;q=0.9")

        // Preserve SDK's exact timestamp so JmApiClient AES response decryption succeeds!
        val existingTs = original.header("tokenparam")?.substringBefore(',')?.takeIf { it.isNotBlank() }
        val ts = existingTs ?: (System.currentTimeMillis() / 1000L).toString()
        builder
            .removeHeader("token")
            .removeHeader("tokenparam")
            .header("Token", OfficialApiSignature.token(ts))
            .header("Tokenparam", OfficialApiSignature.tokenParam(ts))

        // Match Android's EmbeddedOfficialApiRequest: POST FormBody -> MultipartBody.FORM
        val form = original.body as? FormBody
        if (original.method == "POST" && form != null && newUrl.encodedPath != "/tag_block") {
            val multipart = MultipartBody.Builder().setType(MultipartBody.FORM).apply {
                for (i in 0 until form.size) {
                    addFormDataPart(form.name(i), form.value(i))
                }
            }.build()
            builder
                .removeHeader("Content-Type")
                .removeHeader("Content-Length")
                .method(original.method, multipart)
        }
        return builder.build()
    }

    private val configuration: JmConfiguration = JmConfiguration.Builder()
        .clientType(ClientType.API)
        .apiDomains(initialApiDomains)
        .timeout(Duration.ofSeconds(10))
        .retryTimes(0)
        .downloadThreadPoolSize(2)
        .domainProbeTimeoutMs(3_000)
        .build()

    private val sdkContext = OkHttpBuilder.build(configuration).also {
        // Immediately mark SDK domain manager initialized so first request never stalls
        // inside JmDomainManager.blockUntilInitialized() waiting for background discovery.
        it.domainManager.setInitialized(true)
    }

    private val avsCookieNetworkInterceptor = Interceptor { chain ->
        val req = chain.request()
        val avs = activeAvsCookie
        if (avs.isNullOrBlank()) {
            return@Interceptor chain.proceed(req)
        }
        val existing = req.header("Cookie").orEmpty()
        val parts = existing
            .split(';')
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("AVS=", ignoreCase = true) }
        val merged = (parts + "AVS=$avs").joinToString("; ")
        chain.proceed(req.newBuilder().header("Cookie", merged).build())
    }

    private val rawApiHttpClient: OkHttpClient = sdkContext.client.newBuilder()
        .connectionPool(sharedConnectionPool)
        .dispatcher(Dispatcher().apply {
            maxRequests = 32
            maxRequestsPerHost = 12
        })
        .dns(dohDns)
        .proxySelector(dynamicProxySelector)
        .apply { interceptors().removeAll { it is RetryAndDomainRedirectInterceptor } }
        .addNetworkInterceptor(avsCookieNetworkInterceptor)
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .writeTimeout(10, TimeUnit.SECONDS)
        .callTimeout(15, TimeUnit.SECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .retryOnConnectionFailure(false)
        .build()

    val httpClient: OkHttpClient = rawApiHttpClient.newBuilder()
        .callTimeout(25, TimeUnit.SECONDS)
        .addInterceptor(apiRoutingInterceptor)
        .build()

    val imageHttpClient: OkHttpClient = OkHttpClient.Builder()
        .connectionPool(sharedConnectionPool)
        .dispatcher(Dispatcher().apply {
            // OkHttp default maxRequestsPerHost=5 severely throttles 12-way covers + 6-way reader pages!
            maxRequests = 64
            maxRequestsPerHost = 16
        })
        .dns(dohDns)
        .proxySelector(dynamicProxySelector)
        .connectTimeout(3500, TimeUnit.MILLISECONDS)
        .readTimeout(6, TimeUnit.SECONDS)
        .callTimeout(25, TimeUnit.SECONDS)
        .addInterceptor { chain ->
            val req = chain.request().newBuilder()
                .header("User-Agent", DESKTOP_MOBILE_UA)
                .build()
            chain.proceed(req)
        }
        .build()

    private val apiClient = JmApiClient(configuration, httpClient, sdkContext.cookieManager, sdkContext.domainManager)

    @Volatile
    private var bootstrapped = false

    suspend fun bootstrap(): Unit = withContext(Dispatchers.IO) {
        if (bootstrapped) return@withContext
        bootstrapped = true
        DesktopLog.info("Network", "启动初始化：内置 API 候选 ${initialApiDomains.size} 条，CDN 候选 ${JM_IMAGE_HOSTS.size} 条")
        runCatching {
            val settingMap = apiClient.setting()
            val imgHost = normalizeJmImageHost(settingMap["img_host"]?.toString())
            if (imgHost != null) {
                _imageHosts.value = (listOf(imgHost) + JM_IMAGE_HOSTS).distinct()
                DesktopLog.info("Network", "获取官方首选图片 CDN: $imgHost (当前 API: ${_activeApiHost.value})")
            }
        }.onFailure {
            DesktopLog.error("Network", "/setting 读取失败，继续使用内置 CDN 池", it)
        }
        // Auto-restore saved credentials if present
        val savedUser = storage.settings.value.savedUsername
        val savedPass = storage.savedPassword()
        if (savedUser.isNotBlank() && savedPass.isNotBlank() && _user.value == null) {
            runCatching {
                val u = loginInternal(savedUser, savedPass)
                _user.value = u
                DesktopLog.info("Auth", "自动恢复登录成功: ${u.username}")
            }.onFailure {
                DesktopLog.error("Auth", "自动恢复登录失败", it)
            }
        }
    }

    private fun captureSessionCookiesFromSdk() {
        runCatching {
            val fromApi = apiClient.cookies.firstOrNull { it.name.equals("AVS", ignoreCase = true) }?.value
            val fromStore = sdkContext.cookieManager.cookieStore.cookies
                .firstOrNull { it.name.equals("AVS", ignoreCase = true) }?.value
            val token = fromApi?.takeIf { it.isNotBlank() } ?: fromStore?.takeIf { it.isNotBlank() }
            if (!token.isNullOrBlank()) {
                activeAvsCookie = token
                DesktopLog.info("Auth", "已同步活动会话 AVS Cookie（跨域名生效）")
            }
        }
    }

    private fun <T> withApiCall(label: String, block: () -> T): T {
        return try {
            block()
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            DesktopLog.error("API", "$label 请求失败", t)
            throw t
        }
    }

    private inline fun <T> runCatchingCancellable(block: () -> T): Result<T> =
        try {
            Result.success(block())
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            Result.failure(t)
        }

    suspend fun login(username: String, password: String): Result<User> = withContext(Dispatchers.IO) {
        runCatching {
            val u = loginInternal(username.trim(), password)
            storage.saveCredentials(username.trim(), password)
            _user.value = u
            DesktopLog.info("Auth", "登录成功: ${u.username} (Lv.${u.level})")
            u
        }.onFailure {
            DesktopLog.error("Auth", "登录失败", it)
        }
    }

    private fun loginInternal(username: String, password: String): User {
        val info: JmUserInfo = withApiCall("login") { apiClient.login(username, password) }
        captureSessionCookiesFromSdk()
        return User(
            id = info.uid.toIntOrNull() ?: 0,
            username = info.username.ifBlank { username },
            password = password,
            avatar = info.avatarUrl.orEmpty(),
            level = info.level,
            levelName = info.levelName.orEmpty(),
            currentLevelExp = info.currentExp.toInt(),
            nextLevelExp = info.nextLevelExp.toInt(),
            currentCollectCount = info.albumFavorites,
            maxCollectCount = info.maxAlbumFavorites,
            jCoin = info.coin,
        )
    }

    suspend fun logout() = withContext(Dispatchers.IO) {
        runCatching { apiClient.logout() }
        activeAvsCookie = null
        sdkContext.cookieManager.cookieStore.removeAll()
        storage.clearCredentials()
        _user.value = null
        DesktopLog.info("Auth", "已退出登录")
    }

    suspend fun fetchPromoteSections(): Result<List<DesktopPromoteSection>> = withContext(Dispatchers.IO) {
        runCatchingCancellable {
            val list = withApiCall("getPromote") { apiClient.getPromote() }
            val mapped = list
                .filterNot { it.id == "1001" || it.id == "1002" || it.type == "library" || it.type == "novels" }
                .map { sec ->
                    val comics = sec.content.orEmpty().mapNotNull { mapPromoteComic(it) }
                    DesktopPromoteSection(
                        id = sec.id.orEmpty(),
                        title = sec.title.orEmpty().ifBlank { "推荐专区" },
                        raw = sec,
                        initialComics = comics,
                    )
                }
                .filter { it.initialComics.isNotEmpty() }
            // Match Android HomeViewModel.swapFirstTwoHomePages: put "C108&推荐本本" (index 1) first as default!
            if (mapped.size >= 2) {
                listOf(mapped[1], mapped[0]) + mapped.drop(2)
            } else {
                mapped
            }
        }
    }

    suspend fun fetchPromoteMore(section: JmPromoteCategory, page: Int): Result<DesktopPagedComics> =
        withContext(Dispatchers.IO) {
            runCatchingCancellable {
                val res = withApiCall("getPromoteList") { apiClient.getPromoteList(section, page) }
                DesktopPagedComics(
                    comics = res.content.orEmpty().mapNotNull(::mapAlbumMetaOrNull),
                    currentPage = res.currentPage,
                    totalPages = res.totalPages.coerceAtLeast(1),
                    totalItems = res.totalItems,
                )
            }
        }

    suspend fun fetchLatest(page: Int): Result<DesktopPagedComics> = withContext(Dispatchers.IO) {
        runCatching {
            val res = withApiCall("getLatest") { apiClient.getLatest(page) }
            DesktopPagedComics(
                comics = res.content.orEmpty().mapNotNull(::mapAlbumMetaOrNull),
                currentPage = res.currentPage,
                totalPages = res.totalPages.coerceAtLeast(1),
                totalItems = res.totalItems,
            )
        }
    }

    suspend fun fetchRandomRecommend(): Result<List<Comic>> = withContext(Dispatchers.IO) {
        runCatching {
            val list = withApiCall("getRandomRecommend") { apiClient.getRandomRecommend() }
            list.mapNotNull(::mapAlbumMetaOrNull)
        }
    }

    /**
     * Local taste-driven "猜你喜欢": samples frequent tags from local downloads & recent history,
     * queries matching comics and shuffles; falls back to random recommend if no local taste yet.
     */
    suspend fun fetchForYouRecommendations(): Result<Pair<String?, List<Comic>>> = withContext(Dispatchers.IO) {
        runCatching {
            val tagFreq = linkedMapOf<String, Int>()
            storage.downloads.value.forEach { dl ->
                dl.tags.forEach { t ->
                    val clean = t.trim()
                    if (clean.length in 2..14) tagFreq[clean] = (tagFreq[clean] ?: 0) + 2
                }
            }
            val topTags = tagFreq.entries.sortedByDescending { it.value }.take(8).map { it.key }
            val chosenTag = topTags.randomOrNull()
            if (chosenTag != null) {
                val randomPage = (1..3).random()
                val res = searchComics("+$chosenTag", OrderBy.MOST_LIKED, TimeOption.ALL, randomPage).getOrNull()
                val list = res?.comics.orEmpty().shuffled()
                if (list.isNotEmpty()) return@runCatching chosenTag to list
            }
            null to fetchRandomRecommend().getOrThrow().shuffled()
        }
    }

    suspend fun fetchCategoryOrRanking(
        category: Category,
        orderBy: OrderBy,
        timeOption: TimeOption,
        page: Int,
    ): Result<DesktopPagedComics> = withContext(Dispatchers.IO) {
        runCatching {
            val query = SearchQuery.Builder()
                .category(category)
                .orderBy(orderBy)
                .time(timeOption)
                .page(page)
                .build()
            val res = withApiCall("getCategories") { apiClient.getCategories(query) }
            DesktopPagedComics(
                comics = res.content.orEmpty().mapNotNull(::mapAlbumMetaOrNull),
                currentPage = res.currentPage,
                totalPages = res.totalPages.coerceAtLeast(1),
                totalItems = res.totalItems,
            )
        }
    }

    suspend fun fetchWeeklyMeta(): Result<DesktopWeeklyMeta> = withContext(Dispatchers.IO) {
        runCatching {
            val picks = withApiCall("getWeeklyPicksList") { apiClient.getWeeklyPicksList() }
            DesktopWeeklyMeta(
                periods = picks.categories.orEmpty().map { c ->
                    DesktopWeeklyPeriod(c.id().orEmpty(), c.title().orEmpty(), c.time().orEmpty())
                },
                types = picks.type.orEmpty().map { t ->
                    DesktopWeeklyType(t.id().orEmpty(), t.title().orEmpty())
                },
            )
        }
    }

    suspend fun fetchWeeklyDetail(categoryId: String): Result<List<Comic>> = withContext(Dispatchers.IO) {
        runCatching {
            val detail = withApiCall("getWeeklyPicksDetail($categoryId)") {
                apiClient.getWeeklyPicksDetail(categoryId)
            }
            detail.list.orEmpty().mapNotNull(::mapAlbumMetaOrNull)
        }
    }

    suspend fun fetchDinnerList(page: Int): Result<Pair<Int, List<DesktopDinnerSummary>>> =
        withContext(Dispatchers.IO) {
            runCatching {
                val decoded = executeSignedGet("blogs", mapOf("page" to page.toString(), "blog_type" to "dinner"))
                val json = JsonParser.parseString(decoded).asJsonObject
                val rows = json.getAsJsonArray("list")
                val count = json.get("count")?.takeUnless { it.isJsonNull }?.asInt ?: 0
                val host = _imageHosts.value.firstOrNull().orEmpty()
                val items = rows?.mapNotNull { el ->
                    val obj = el.asJsonObject
                    val id = obj.get("id")?.takeUnless { it.isJsonNull }?.asString?.toIntOrNull()
                        ?: return@mapNotNull null
                    val rawTitle = obj.get("title")?.takeUnless { it.isJsonNull }?.asString.orEmpty()
                    val photo = obj.get("photo")?.takeUnless { it.isJsonNull }?.asString.orEmpty()
                    val date = obj.get("date")?.takeUnless { it.isJsonNull }?.asString.orEmpty()
                    val coverUrl = normalizeArticleImageUrl(photo, host)
                    DesktopDinnerSummary(
                        id = id,
                        title = Jsoup.parseBodyFragment(rawTitle).text().ifBlank { "文章 #$id" },
                        coverUrl = coverUrl,
                        date = date,
                    )
                }.orEmpty()
                count to items
            }
        }

    suspend fun fetchDinnerArticle(articleId: Int): Result<DesktopDinnerArticle> =
        withContext(Dispatchers.IO) {
            runCatching {
                val decoded = executeSignedGet("blog", mapOf("id" to articleId.toString()))
                val json = JsonParser.parseString(decoded).asJsonObject
                val info = json.getAsJsonObject("info") ?: error("文章内容为空")
                val title = Jsoup.parseBodyFragment(
                    info.get("title")?.takeUnless { it.isJsonNull }?.asString.orEmpty()
                ).text()
                val date = info.get("date")?.takeUnless { it.isJsonNull }?.asString.orEmpty()
                val rawHtml = info.get("content")?.takeUnless { it.isJsonNull }?.asString.orEmpty()
                val host = _imageHosts.value.firstOrNull().orEmpty()

                val doc = Jsoup.parseBodyFragment(rawHtml)
                val blocks = mutableListOf<DesktopDinnerBlock>()
                val linkedIds = linkedSetOf<Int>()

                // Extract JM IDs from links and text
                doc.select("a[href]").forEach { a ->
                    val href = a.attr("href")
                    Regex("(?:album/|photo/|JM)(\\d{5,8})", RegexOption.IGNORE_CASE).findAll(href).forEach { m ->
                        m.groupValues[1].toIntOrNull()?.let { linkedIds += it }
                    }
                }
                Regex("(?:JM|jm)\\s*(\\d{5,8})").findAll(doc.text()).forEach { m ->
                    m.groupValues[1].toIntOrNull()?.let { linkedIds += it }
                }

                doc.body().children().forEach { el ->
                    el.select("img").forEach { img ->
                        val src = img.attr("data-original").ifBlank { img.attr("src") }
                        val resolved = normalizeArticleImageUrl(src, host)
                        if (resolved.isNotBlank()) blocks += DesktopDinnerBlock(imageUrl = resolved)
                    }
                    val txt = el.text().trim()
                    if (txt.isNotBlank()) blocks += DesktopDinnerBlock(text = txt)
                }
                if (blocks.isEmpty()) {
                    val plain = doc.text().trim()
                    if (plain.isNotBlank()) blocks += DesktopDinnerBlock(text = plain)
                }

                DesktopDinnerArticle(
                    id = articleId,
                    title = title.ifBlank { "文章 #$articleId" },
                    date = date,
                    blocks = blocks,
                    linkedComicIds = linkedIds.toList(),
                )
            }
        }

    private fun executeSignedGet(path: String, params: Map<String, String>): String {
        val url = HttpUrl.Builder()
            .scheme("https")
            .host(JmConstants.PLACEHOLDER_HOST)
            .addPathSegment(path)
            .apply { params.forEach { (k, v) -> addQueryParameter(k, v) } }
            .build()
        val ts = (System.currentTimeMillis() / 1000L).toString()
        val req = Request.Builder()
            .url(url)
            .header("Token", OfficialApiSignature.token(ts))
            .header("Tokenparam", OfficialApiSignature.tokenParam(ts))
            .build()
        val rawResp = httpClient.newCall(req).execute()
        return rawResp.use { resp ->
            JmApiResponse(resp, ts).apply { requireSuccess() }.decodedData
        }
    }

    private fun normalizeArticleImageUrl(raw: String, imageHost: String): String {
        val trimmed = raw.trim()
        if (trimmed.isBlank()) return ""
        return when {
            trimmed.startsWith("https://") || trimmed.startsWith("http://") -> trimmed
            trimmed.startsWith("//") -> "https:$trimmed"
            trimmed.startsWith("/") && imageHost.isNotBlank() -> "https://$imageHost$trimmed"
            imageHost.isNotBlank() -> "https://$imageHost/$trimmed"
            else -> ""
        }
    }

    suspend fun searchComics(
        queryText: String,
        orderBy: OrderBy = OrderBy.LATEST,
        timeOption: TimeOption = TimeOption.ALL,
        page: Int = 1,
    ): Result<DesktopPagedComics> = withContext(Dispatchers.IO) {
        runCatchingCancellable {
            val query = SearchQuery.Builder()
                .text(queryText)
                .orderBy(orderBy)
                .time(timeOption)
                .page(page)
                .build()
            val res = withApiCall("search") { apiClient.search(query) }
            DesktopPagedComics(
                comics = res.content.orEmpty().mapNotNull(::mapAlbumMetaOrNull),
                currentPage = res.currentPage,
                totalPages = res.totalPages.coerceAtLeast(1),
                totalItems = res.totalItems,
            )
        }
    }

    suspend fun fetchHotTags(): Result<List<String>> = withContext(Dispatchers.IO) {
        runCatching {
            withApiCall("getHotTags") { apiClient.getHotTags() }.orEmpty()
        }
    }

    suspend fun fetchComicDetail(comicId: Int): Result<Comic> = withContext(Dispatchers.IO) {
        runCatchingCancellable {
            val album: JmAlbum = withApiCall("getAlbum($comicId)") { apiClient.getAlbum(comicId.toString()) }
            mapAlbum(album)
        }
    }

    suspend fun fetchChapter(chapterId: Int): Result<DesktopChapterData> = withContext(Dispatchers.IO) {
        runCatchingCancellable {
            val photo = withApiCall("getPhoto($chapterId)") { apiClient.getPhoto(chapterId.toString()) }
            val scramble = photo.scrambleId?.toLongOrNull() ?: 220980L
            val pid = photo.id.toLongOrNull() ?: chapterId.toLong()
            val pages = photo.images.orEmpty().map { img: JmImage ->
                val rawUrl = img.downloadUrl.orEmpty().ifBlank { img.url.orEmpty() }
                val path = runCatching { URI(rawUrl).path }.getOrNull()
                    ?.takeIf { it.startsWith("/media/") }
                    ?: "/media/photos/$pid/${img.filename}"
                DesktopChapterPage(
                    photoId = img.photoId?.toLongOrNull() ?: pid,
                    scrambleId = img.scrambleId?.toLongOrNull() ?: scramble,
                    filename = img.filename.orEmpty(),
                    urlPath = path,
                    rawUrl = rawUrl,
                )
            }
            DesktopChapterData(
                chapterId = chapterId,
                albumId = photo.albumId?.toIntOrNull() ?: chapterId,
                title = photo.title.orEmpty().ifBlank { "第 ${photo.sortOrder} 话" },
                pages = pages,
            )
        }
    }

    suspend fun fetchComments(albumId: Int, page: Int): Result<Pair<Int, List<Comment>>> =
        withContext(Dispatchers.IO) {
            runCatching {
                val query = ForumQuery.album(albumId.toString()).page(page).build()
                val res = withApiCall("getComments($albumId)") { apiClient.getComments(query) }
                res.total to res.list.orEmpty().map(::mapComment)
            }
        }

    suspend fun fetchUserComments(page: Int): Result<Pair<Int, List<Comment>>> =
        withContext(Dispatchers.IO) {
            runCatching {
                val uid = _user.value?.id?.takeIf { it > 0 }?.toString()
                    ?: throw IllegalStateException("请先登录账号")
                val query = ForumQuery.user(uid).page(page).build()
                val res = withApiCall("getUserComments($uid)") { apiClient.getComments(query) }
                res.total to res.list.orEmpty().map(::mapComment)
            }
        }

    suspend fun postComment(albumId: Int, content: String, replyToCommentId: Int? = null): Result<Unit> =
        withContext(Dispatchers.IO) {
            runCatching {
                if (replyToCommentId != null && replyToCommentId > 0) {
                    apiClient.replyToComment(albumId.toString(), content, replyToCommentId.toString())
                } else {
                    apiClient.postComment(albumId.toString(), content)
                }
                Unit
            }
        }

    suspend fun fetchFavorites(
        folderId: Int,
        page: Int,
        sortByUpdate: Boolean = false,
    ): Result<DesktopFavoriteResult> = withContext(Dispatchers.IO) {
        runCatchingCancellable {
            val query = FavoriteQuery.Builder().folderId(folderId).page(page).build()
            val res = withApiCall("getFavorites") { apiClient.getFavorites(query, sortByUpdate) }
            DesktopFavoriteResult(
                comics = res.content.orEmpty().map(::mapAlbumMeta),
                folders = res.folderList.orEmpty(),
                currentPage = res.currentPage,
                totalPages = res.totalPages.coerceAtLeast(1),
                totalItems = res.totalItems,
            )
        }
    }

    suspend fun toggleFavorite(comicId: Int, folderId: String = "0"): Result<Unit> =
        withContext(Dispatchers.IO) {
            runCatching {
                apiClient.toggleAlbumFavorite(comicId.toString(), folderId)
                Unit
            }
        }

    suspend fun moveFavorite(comicId: Int, folderId: String): Result<Unit> =
        withContext(Dispatchers.IO) {
            runCatching {
                apiClient.manageFavoriteFolder(FavoriteFolderType.MOVE, folderId, comicId.toString(), "")
                Unit
            }
        }

    suspend fun createFavoriteFolder(name: String): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            apiClient.manageFavoriteFolder(FavoriteFolderType.ADD, "", "", name)
            Unit
        }
    }

    suspend fun renameFavoriteFolder(folderId: String, newName: String): Result<Unit> =
        withContext(Dispatchers.IO) {
            runCatching {
                apiClient.manageFavoriteFolder(FavoriteFolderType.EDIT, folderId, "", newName)
                Unit
            }
        }

    suspend fun deleteFavoriteFolder(folderId: String): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            apiClient.manageFavoriteFolder(FavoriteFolderType.DELETE, folderId, "", "")
            Unit
        }
    }

    suspend fun toggleLike(comicId: Int): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            apiClient.toggleAlbumLike(comicId.toString())
            Unit
        }
    }

    suspend fun fetchNotifications(): Result<List<DesktopNotificationItem>> = withContext(Dispatchers.IO) {
        runCatching {
            val page = withApiCall("getNotifications") { apiClient.getNotifications() }
            page.list.orEmpty().map { n ->
                DesktopNotificationItem(
                    id = n.id().orEmpty(),
                    title = n.title().orEmpty().ifBlank { "站内通知" },
                    content = Jsoup.parseBodyFragment(n.content().orEmpty()).text(),
                    time = n.time().orEmpty(),
                    unread = !n.read(),
                )
            }
        }
    }

    suspend fun markNotificationRead(id: String): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            apiClient.markNotification(id, 1)
            Unit
        }
    }

    suspend fun fetchDailySignInDetail(): Result<DesktopSignInDetail> = withContext(Dispatchers.IO) {
        runCatching {
            val uid = _user.value?.id?.takeIf { it > 0 }?.toString()
                ?: throw IllegalStateException("请先登录账号")
            val status = withApiCall("getDailyCheckInStatus") { apiClient.getDailyCheckInStatus(uid) }
            val flatDays = status.record.orEmpty().flatten().mapIndexed { idx, item ->
                DesktopSignInDay(
                    dayNumber = idx + 1,
                    date = item.date().orEmpty(),
                    signed = item.signed() == true,
                    bonus = item.bonus(),
                )
            }
            DesktopSignInDetail(
                dailyId = status.dailyId,
                eventName = status.eventName.orEmpty().ifBlank { "每日签到" },
                progress = status.currentProgress.orEmpty(),
                rewardSummary = "3 日奖励：${status.threeDaysCoin.orEmpty()} 金币 / ${status.threeDaysExp.orEmpty()} 经验 · 7 日奖励：${status.sevenDaysCoin.orEmpty()} 金币 / ${status.sevenDaysExp.orEmpty()} 经验",
                days = flatDays,
            )
        }
    }

    suspend fun performDailySignIn(dailyId: Int): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val uid = _user.value?.id?.takeIf { it > 0 }?.toString()
                ?: throw IllegalStateException("请先登录账号")
            withApiCall("doDailyCheckin") { apiClient.doDailyCheckin(uid, dailyId.toString()) }
            Unit
        }
    }

    suspend fun fetchLatestGithubRelease(): Result<DesktopReleaseInfo> = withContext(Dispatchers.IO) {
        runCatching {
            val req = Request.Builder()
                .url("https://api.github.com/repos/seethith/Hitonsee/releases/latest")
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", "Hitonsee-Desktop")
                .build()
            imageHttpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) error("HTTP ${resp.code}")
                val json = JsonParser.parseString(resp.body.string()).asJsonObject
                DesktopReleaseInfo(
                    tagName = json.get("tag_name")?.asString.orEmpty(),
                    title = json.get("name")?.asString.orEmpty(),
                    notes = json.get("body")?.asString.orEmpty(),
                    htmlUrl = json.get("html_url")?.asString
                        ?: "https://github.com/seethith/Hitonsee/releases",
                )
            }
        }
    }

    suspend fun runDiagnostics(): Pair<List<DesktopDiagnosticLine>, List<DesktopDiagnosticLine>> =
        withContext(Dispatchers.IO) {
            val apiLines = initialApiDomains.take(6).map { host ->
                var ok = false
                var detail = ""
                val elapsed = measureTimeMillis {
                    runCatching {
                        val ts = (System.currentTimeMillis() / 1000L).toString()
                        val req = Request.Builder()
                            .url("https://$host/setting")
                            .header("Token", OfficialApiSignature.token(ts))
                            .header("Tokenparam", OfficialApiSignature.tokenParam(ts))
                            .build()
                        imageHttpClient.newCall(req).execute().use { resp ->
                            ok = resp.code in 200..299
                            detail = "HTTP ${resp.code}"
                        }
                    }.onFailure {
                        detail = it.message ?: it.javaClass.simpleName
                    }
                }
                DesktopDiagnosticLine(host, ok, elapsed, detail)
            }
            val cdnLines = _imageHosts.value.take(6).map { host ->
                var ok = false
                var detail = ""
                val elapsed = measureTimeMillis {
                    runCatching {
                        val req = Request.Builder()
                            .url("https://$host/media/albums/422866_3x4.jpg")
                            .header("Range", "bytes=0-1023")
                            .build()
                        imageHttpClient.newCall(req).execute().use { resp ->
                            ok = resp.code in 200..299 || resp.code == 206
                            detail = "HTTP ${resp.code}"
                        }
                    }.onFailure {
                        detail = it.message ?: it.javaClass.simpleName
                    }
                }
                DesktopDiagnosticLine(host, ok, elapsed, detail)
            }
            apiLines to cdnLines
        }

    private fun mapAlbumMeta(meta: JmAlbumMeta): Comic = Comic.create(
        id = meta.id?.toIntOrNull() ?: 0,
        name = meta.title.orEmpty(),
        authorList = meta.authors.orEmpty().filter { it.isNotBlank() },
    ).copy(
        tagList = meta.tags.orEmpty().filter { it.isNotBlank() },
        description = meta.description.orEmpty(),
    )

    private fun mapAlbumMetaOrNull(meta: JmAlbumMeta): Comic? {
        val comic = mapAlbumMeta(meta)
        return comic.takeUnless {
            isJmPlaceholderComic(
                id = it.id,
                name = it.name,
                authors = it.authorList,
                description = it.description,
            )
        }
    }

    private fun mapAlbum(album: JmAlbum): Comic {
        val chapters = album.photoMetas.orEmpty().map { ch ->
            ComicChapter(
                id = ch.id?.toIntOrNull() ?: 0,
                name = ch.title.orEmpty().ifBlank { "第 ${ch.sortOrder} 话" },
            )
        }
        return Comic(
            id = album.id?.toIntOrNull() ?: 0,
            name = album.title.orEmpty(),
            authorList = album.authors.orEmpty().filter { it.isNotBlank() },
            description = album.description.orEmpty(),
            readCount = parseCompactInt(album.views),
            likeCount = parseCompactInt(album.likes),
            commentCount = album.commentCount,
            tagList = album.tags.orEmpty().filter { it.isNotBlank() },
            roleList = album.actors.orEmpty().filter { it.isNotBlank() },
            workList = album.works.orEmpty().filter { it.isNotBlank() },
            isCollect = album.isFavorite,
            relateComicList = album.relatedAlbums.orEmpty().mapNotNull(::mapAlbumMetaOrNull),
            comicChapterList = chapters,
            seriesId = album.seriesId.orEmpty(),
            price = album.price?.toIntOrNull() ?: 0,
            isBuy = album.purchased == "1" || album.purchased.equals("true", ignoreCase = true),
            addTime = album.addTime.orEmpty(),
        )
    }

    private fun mapComment(c: JmComment): Comment = Comment(
        userId = c.userId?.toIntOrNull() ?: 0,
        comicId = c.aid?.toIntOrNull() ?: 0,
        id = c.commentId?.toIntOrNull() ?: 0,
        time = c.postDate.orEmpty(),
        content = c.content.orEmpty(),
        username = c.username.orEmpty(),
        nickname = c.nickname.orEmpty().ifBlank { c.username.orEmpty() },
        avatar = c.photo.orEmpty(),
        parentId = c.parentCommentId?.toIntOrNull() ?: 0,
        spoiler = c.isSpoiler,
        replyCommentList = c.replys.orEmpty().map(::mapComment),
        sourceComicName = c.name.orEmpty(),
    )

    private fun mapPromoteComic(map: Map<*, *>): Comic? {
        val id = map["id"]?.toString()?.toIntOrNull() ?: return null
        val name = map["name"]?.toString().orEmpty()
        val author = map["author"]?.toString().orEmpty()
        val description = map["description"]?.toString().orEmpty()
        val updateAt = map["update_at"]?.toString()?.toLongOrNull()
        val authors = if (author.isNotBlank()) listOf(author) else emptyList()
        if (isJmPlaceholderComic(id = id, name = name, authors = authors, description = description, updateAt = updateAt)) {
            return null
        }
        return Comic.create(
            id = id,
            name = name,
            authorList = authors,
        )
    }

    private fun parseCompactInt(raw: String?): Int {
        val s = raw?.trim()?.uppercase().orEmpty()
        if (s.isBlank()) return 0
        return when {
            s.endsWith("K") -> ((s.dropLast(1).toDoubleOrNull() ?: 0.0) * 1000).toInt()
            s.endsWith("M") -> ((s.dropLast(1).toDoubleOrNull() ?: 0.0) * 1_000_000).toInt()
            else -> s.replace(",", "").toIntOrNull() ?: 0
        }
    }
}
