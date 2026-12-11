package com.par9uet.jm.network

import okhttp3.Cookie
import okhttp3.HttpUrl
import okhttp3.Headers
import okhttp3.Request
import com.par9uet.jm.storage.CookieStorage

/** Keep response-header AVS out of the candidate jar; SDK login writes the JSON `s` itself. */
internal fun Headers.withoutEmbeddedSessionCookie(): Headers = newBuilder().apply {
    removeAll("Set-Cookie")
    values("Set-Cookie").filterNot {
        it.substringBefore('=').trim().equals(EMBEDDED_SESSION_COOKIE_NAME, ignoreCase = true)
    }.forEach { add("Set-Cookie", it) }
}.build()

/**
 * 内置 API 的**会话令牌** cookie 名。
 *
 * 单写者不变量：只有登录流程（`EmbeddedClientManager.activateCandidateSession`）能写它。
 * 请求侧见 [embeddedCookiesForRequest]，响应侧见 [mergeEmbeddedResponseCookies]。
 */
internal const val EMBEDDED_SESSION_COOKIE_NAME = "AVS"

/** Replace SDK/stale auth headers, and send the committed session only to trusted API hosts. */
internal fun Request.withEmbeddedAuthHeaders(
    cookies: List<Cookie>,
    bearerToken: String?,
    trustedDomains: Collection<String>,
): Request =
    newBuilder().removeHeader("Cookie").removeHeader("Authorization").apply {
        if (url.isHttps && url.host in trustedDomains) {
            if (cookies.isNotEmpty()) header("Cookie", cookies.joinToString("; ") { "${it.name}=${it.value}" })
            if (!bearerToken.isNullOrBlank()) header("Authorization", "Bearer $bearerToken")
        }
    }.build()

/** Each API route uses cookies issued by that exact host. */
internal fun embeddedCookiesForRequest(
    stored: List<Cookie>,
    url: HttpUrl,
    trustedDomains: Collection<String>,
    now: Long = System.currentTimeMillis(),
): List<Cookie> {
    if (!url.isHttps || url.host !in trustedDomains) return emptyList()
    val eligible = stored.filter { cookie ->
        cookie.expiresAt > now && cookie.domain == url.host && cookie.matches(url)
    }
    val avs = eligible.lastOrNull { it.isEmbeddedSessionCookie() && it.value.isNotBlank() }
    return eligible.filterNot(Cookie::isEmbeddedSessionCookie) + listOfNotNull(avs)
}

internal fun Cookie.isEmbeddedSessionCookie(): Boolean =
    name.equals(EMBEDDED_SESSION_COOKIE_NAME, ignoreCase = true)

/** A route is ready for authenticated work only when its own root session cookie is usable. */
internal fun hasEmbeddedSessionCookie(
    stored: List<Cookie>,
    host: String,
    now: Long = System.currentTimeMillis(),
): Boolean = stored.any {
    it.isEmbeddedSessionCookie() && it.domain == host && it.path == "/" &&
        it.value.isNotBlank() && it.expiresAt > now
}

/** Merge Set-Cookie changes instead of trusting SDK getCookies(), which is scoped to loginHost. */
internal fun mergeEmbeddedCookies(
    stored: List<Cookie>,
    received: List<Cookie>,
    now: Long = System.currentTimeMillis(),
): List<Cookie> = (stored + received)
    .associateBy { Triple(it.name, it.domain, it.path) }.values
    .filter { it.expiresAt > now }

/**
 * **网络拦截器专用的响应侧合并：非会话 cookie 照常合并，会话令牌一律忽略。**
 *
 * 为什么必须单独一条规则：原来的合并只判「请求是否打在可信域」，**不判该请求是否需要会话**。
 * 于是任何一次公开 API 响应只要带 `Set-Cookie: AVS=...`，就能
 *  - 按 `(name, domain, path)` 原地**改写**持久化会话快照，或
 *  - 新增一个**同名不同域**的 AVS。
 * 而请求侧 [embeddedCookiesForRequest] 在多个同名 AVS 之间是**按列表顺序取第一个**，
 * 一旦选到旧值，表现就是「登录成功、几秒后所有认证请求 401」。
 *
 * 对齐官方语义：JMComic3 v2.1.8 从不合并 CookieJar，它发出的
 * `Cookie: AVS=<最近一次登录响应的 s>`（`api/HttpUtil.ts:111,155,208,262`）——
 * **会话令牌只有一个来源：登录响应**。这里把这条不变量落到响应侧。
 *
 * 代价：若服务端将来真的通过普通响应轮换 AVS，我们不会跟进。
 * 那等于改用官方不存在的机制，届时应当在登录流程里显式处理，而不是靠副作用合并。
 */
internal fun mergeEmbeddedResponseCookies(
    stored: List<Cookie>,
    received: List<Cookie>,
    now: Long = System.currentTimeMillis(),
): List<Cookie> = mergeEmbeddedCookies(
    stored = stored,
    received = received.filterNot(Cookie::isEmbeddedSessionCookie),
    now = now,
)

/** Caller has already validated the response host and holds the current session lock. */
internal fun persistEmbeddedResponseCookies(storage: CookieStorage, received: List<Cookie>) {
    val stored = storage.getOrNull() ?: return
    val merged = mergeEmbeddedResponseCookies(stored, received)
    if (stored.toSet() != merged.toSet()) storage.set(merged)
}
