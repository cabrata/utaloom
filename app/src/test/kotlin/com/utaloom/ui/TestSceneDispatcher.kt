package com.utaloom.ui

import kotlinx.coroutines.CoroutineDispatcher
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.coroutines.CoroutineContext

/** Deliver IO and image callbacks on the same thread as the manually driven Compose scene. */
internal class TestSceneDispatcher : CoroutineDispatcher() {
    private val owner = Thread.currentThread()
    private val pending = ConcurrentLinkedQueue<Runnable>()
    override fun isDispatchNeeded(context: CoroutineContext) = Thread.currentThread() !== owner
    override fun dispatch(context: CoroutineContext, block: Runnable) {
        pending.add(block)
    }
    fun drain() {
        check(Thread.currentThread() === owner)
        while (true) (pending.poll() ?: return).run()
    }
}
