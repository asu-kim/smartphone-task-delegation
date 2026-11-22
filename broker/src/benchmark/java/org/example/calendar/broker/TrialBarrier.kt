package org.example.calendar.broker

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Benchmark-only gate immediately before the SQLite transaction. */
object TrialBarrier {
    private data class Gate(val path: String,val task: String,val entered: CountDownLatch=CountDownLatch(1),val resume: CountDownLatch=CountDownLatch(1))
    @Volatile private var gate: Gate?=null
    fun arm(path: String,task: String) { require(path=="request" || path=="cancel"); gate=Gate(path,task) }
    fun arrive(path: String,task: String) {
        val current=gate ?: return
        if (current.path==path && current.task==task) {
            current.entered.countDown()
            check(current.resume.await(45,TimeUnit.SECONDS)) { "Study barrier timed out" }
        }
    }
    fun entered() = gate?.entered?.count==0L
    fun resume() { gate?.resume?.countDown(); gate=null }
}
