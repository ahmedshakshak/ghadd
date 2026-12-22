package com.ghadd.feature.shield

import java.util.concurrent.Executor
import java.util.concurrent.ExecutorService
import java.util.concurrent.RejectedExecutionException

/**
 * Runs work on [delegate], and drops it once that is shut down. Android answers a screenshot from the
 * main thread. An answer that came after the user switched the shield off was refused by the closed
 * thread, and that crashed the app (emulator, 2026-12-22). Nobody waits for that screenshot any more.
 */
internal class DropWhenClosedExecutor(
    private val delegate: ExecutorService,
) : Executor {
    override fun execute(command: Runnable) {
        try {
            delegate.execute(command)
        } catch (e: RejectedExecutionException) {
            if (!delegate.isShutdown) throw e
        }
    }
}
