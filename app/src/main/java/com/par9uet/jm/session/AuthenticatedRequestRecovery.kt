package com.par9uet.jm.session

/** Registered by UserManager without creating a repository -> UserManager DI cycle. */
interface AuthenticatedRequestExecutor {
    suspend fun <T> execute(block: suspend () -> T): T
}
