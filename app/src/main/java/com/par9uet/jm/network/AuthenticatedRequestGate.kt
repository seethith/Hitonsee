package com.par9uet.jm.network

/**
 * Ordering port for authenticated embedded requests. Implemented by the session layer
 * (AuthenticatedSessionGate: while login restoration is running, requests funnel through
 * UserManager's executor; otherwise they wait for a terminal readiness state) and wired
 * in the composition root, so the network client never orchestrates the session itself.
 */
interface AuthenticatedRequestGate {
    suspend fun awaitReady()

    suspend fun <T> run(block: suspend () -> T): T

    /**
     * Establishes a per-host session on a healthy backup API route when the currently
     * authenticated route fails with a server/transport error (modeled on JMComic-Shelf).
     */
    suspend fun establishSessionOnHost(host: String): Boolean = false
}
