package com.par9uet.jm.network

import io.github.jukomu.jmcomic.api.exception.JmComicException
import java.util.concurrent.ExecutorService

/**
 * Contain SDK errors at the executor's fire-and-forget task boundary. Submitted futures still
 * report their errors to their callers, including the explicit asynchronous SDK initialization.
 */
internal class EmbeddedTaskExecutor(
    private val delegate: ExecutorService,
    private val onFailure: (JmComicException) -> Unit,
) : ExecutorService by delegate {
    override fun execute(command: Runnable) {
        delegate.execute {
            try {
                command.run()
            } catch (error: JmComicException) {
                onFailure(error)
            }
        }
    }
}
