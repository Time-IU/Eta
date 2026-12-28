package io.github.mangi.eta.agent.runtime

import java.util.ArrayDeque
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** Standalone pure JVM regressions; no Android, Robolectric, Gradle or network required. */
private class ManualExecutor : Executor {
    val work = ArrayDeque<Runnable>()
    override fun execute(command: Runnable) { work.add(command) }
    fun drain() { while (work.isNotEmpty()) work.removeFirst().run() }
}
private class Clock {
    data class Timer(val action: () -> Unit, var cancelled: Boolean = false)
    val timers = mutableListOf<Timer>()
    val delays = mutableListOf<Long>()
    fun schedule(delay: Long, action: () -> Unit): () -> Unit {
        delays += delay
        val timer = Timer(action)
        timers += timer
        return { timer.cancelled = true }
    }
}
private var passed = 0
private fun test(name: String, body: () -> Unit) {
    body()
    passed++
    println("PASS $name")
}
fun main() {
    test("100000 updates coalesce into one worker task and the latest snapshot") {
        val executor = ManualExecutor()
        val queue = CoalescingWorkQueue<Int>(executor = executor)
        var last = -1
        repeat(100000) { n -> check(queue.publish(1) { last = n }) }
        check(executor.work.size == 1 && queue.retainedKeyCount() == 1)
        check(last == -1)
        executor.drain()
        check(last == 99999)
    }
    test("cancel replaces queued publish; no notification resurrection") {
        val executor = ManualExecutor()
        val queue = CoalescingWorkQueue<Int>(executor = executor)
        val seen = mutableListOf<String>()
        queue.publish(1) { seen += "stale" }
        queue.cancel(1) { seen += "cancel" }
        executor.drain()
        check(seen == listOf("cancel"))
        check(queue.retainedKeyCount() == 0)
    }
    test("policy reset and reused ID preserve cancel-before-new-publish") {
        val executor = ManualExecutor()
        val queue = CoalescingWorkQueue<Int>(executor = executor)
        val seen = mutableListOf<String>()
        queue.publish(1) { seen += "old" }
        queue.cancel(1) { seen += "cancel" }
        queue.publish(1) { seen += "new" }
        executor.drain()
        check(seen == listOf("cancel", "new"))
    }
    test("one-shot notifications do not retain lifetime slots after delivery") {
        val executor = ManualExecutor()
        val queue = CoalescingWorkQueue<Int>(capacity = 2, executor = executor)
        repeat(5000) { key ->
            check(queue.publish(key, retainUntilCancelled = false) {})
            executor.drain()
            check(queue.retainedKeyCount() == 0)
        }
    }
    test("cancel does not affect unrelated notification") {
        val executor = ManualExecutor()
        val queue = CoalescingWorkQueue<Int>(executor = executor)
        val seen = mutableListOf<String>()
        queue.publish(1) { seen += "a" }
        queue.publish(2) { seen += "b" }
        queue.cancel(1) { seen += "cancel-a" }
        executor.drain()
        check(seen.toSet() == setOf("b", "cancel-a"))
    }
    test("full mailbox rejects new keys but preserves all admitted cancellations") {
        val executor = ManualExecutor()
        val queue = CoalescingWorkQueue<Int>(capacity = 2, executor = executor)
        var cancelled = 0
        queue.publish(1) {}
        queue.publish(2) {}
        check(!queue.publish(3) { error("must not run") })
        check(!queue.cancel(3) { error("unknown full key must not run") })
        check(queue.cancel(1) { cancelled++ })
        check(queue.cancel(2) { cancelled++ })
        check(queue.retainedKeyCount() == 2)
        executor.drain()
        check(cancelled == 2 && queue.retainedKeyCount() == 0)
        check(queue.publish(3) {})
        executor.drain()
    }
    test("accepted visible key retains a cancellation slot after successful notify") {
        val executor = ManualExecutor()
        val queue = CoalescingWorkQueue<Int>(capacity = 1, executor = executor)
        queue.publish(1) {}
        executor.drain()
        check(!queue.publish(2) {})
        check(queue.cancel(1) {})
        executor.drain()
        check(queue.publish(2) {})
        executor.drain()
    }
    test("worker failure does not strand cancellation or other keys") {
        val executor = ManualExecutor()
        var failures = 0
        val queue = CoalescingWorkQueue<Int>(executor = executor, onFailure = { failures++ })
        var finished = false
        queue.publish(1) { error("fake binder failure") }
        queue.cancel(2) { finished = true }
        executor.drain()
        check(failures == 1 && finished)
    }
    test("blocked Binder never owns mailbox lock; flood remains bounded; stop is last") {
        val executor = Executors.newSingleThreadExecutor { Thread(it, "test-binder-worker").apply { isDaemon = true } }
        val entered = CountDownLatch(1)
        val unblock = CountDownLatch(1)
        val stopped = CountDownLatch(1)
        val producerDone = CountDownLatch(1)
        val seen = java.util.Collections.synchronizedList(mutableListOf<String>())
        val queue = CoalescingWorkQueue<Int>(capacity = 2, executor = executor)
        try {
            queue.publish(1) { entered.countDown(); check(unblock.await(5, TimeUnit.SECONDS)); seen += "notify" }
            check(entered.await(2, TimeUnit.SECONDS))
            Thread {
                repeat(100000) { queue.publish(1) { seen += "stale" } }
                queue.cancel(1) { seen += "cancel"; stopped.countDown() }
                producerDone.countDown()
            }.apply { isDaemon = true }.start()
            check(producerDone.await(2, TimeUnit.SECONDS)) { "producer blocked on Binder lock" }
            check(queue.retainedKeyCount() == 1)
            unblock.countDown()
            check(stopped.await(2, TimeUnit.SECONDS))
            check(seen == listOf("notify", "cancel"))
        } finally { unblock.countDown(); executor.shutdownNow() }
    }
    test("work can reenter mailbox without deadlock") {
        val executor = ManualExecutor()
        val queue = CoalescingWorkQueue<Int>(executor = executor)
        var done = false
        queue.publish(1) { queue.cancel(1) { done = true } }
        executor.drain()
        check(done && queue.retainedKeyCount() == 0)
    }
    test("foreground retirement fence follows in-flight update and replaces pending refresh") {
        val executor = ManualExecutor()
        val queue = CoalescingWorkQueue<Int>(capacity = 1, executor = executor)
        val seen = mutableListOf<String>()
        queue.publish(1107) { seen += "outdated" }
        queue.cancel(1107) { seen += "foreground-stop-continuation" }
        executor.drain()
        check(seen == listOf("foreground-stop-continuation"))
    }
    test("finite lock uses timeout, renews at half-time and releases once") {
        val clock = Clock()
        val acquires = mutableListOf<Long>()
        var releases = 0
        val policy = RenewingTaskWakeLock({ acquires += it }, { releases++ }, clock::schedule)
        policy.setActive(true)
        repeat(3) { clock.timers.last().action() }
        check(acquires == List(4) { 120000L })
        check(clock.delays.all { it == 60000L })
        policy.setActive(false)
        policy.setActive(false)
        check(releases == 1 && clock.timers.last().cancelled)
    }
    test("duplicate active status never schedules extra timers") {
        val clock = Clock()
        var acquires = 0
        val policy = RenewingTaskWakeLock({ acquires++ }, {}, clock::schedule)
        repeat(1000) { policy.setActive(true) }
        check(acquires == 1 && clock.timers.size == 1)
    }
    test("stale renewal after finish cannot reacquire") {
        val clock = Clock()
        var acquires = 0
        val policy = RenewingTaskWakeLock({ acquires++ }, {}, clock::schedule)
        policy.setActive(true)
        val stale = clock.timers.last()
        policy.setActive(false)
        stale.action()
        check(acquires == 1 && clock.timers.size == 1)
    }
    test("finish -> new task -> old timer cannot leak or renew new generation") {
        val clock = Clock()
        var acquires = 0
        var releases = 0
        val policy = RenewingTaskWakeLock({ acquires++ }, { releases++ }, clock::schedule)
        policy.setActive(true)
        val stale = clock.timers.last()
        policy.setActive(false)
        policy.setActive(true)
        stale.action()
        check(acquires == 2 && releases == 1 && clock.timers.size == 2)
        policy.setActive(false)
        check(releases == 2)
    }
    test("acquire failure retries only with timeout and finish still cancels retry") {
        val clock = Clock()
        var attempts = 0
        var failures = 0
        val policy = RenewingTaskWakeLock({ attempts++; error("permission") }, {}, clock::schedule, { failures++ })
        policy.setActive(true)
        clock.timers.last().action()
        policy.setActive(false)
        check(attempts == 2 && failures == 2 && clock.timers.last().cancelled)
    }
    test("finish reentered during acquire cannot install a renewal after finish") {
        val clock = Clock()
        var releases = 0
        lateinit var policy: RenewingTaskWakeLock
        policy = RenewingTaskWakeLock({ policy.setActive(false) }, { releases++ }, clock::schedule)
        policy.setActive(true)
        check(releases == 1 && clock.timers.isEmpty())
    }
    test("concurrent finish waits for in-flight renewal then releases, stale callback stays dead") {
        val clock = Clock()
        val entered = CountDownLatch(1)
        val unblock = CountDownLatch(1)
        val finished = CountDownLatch(1)
        val calls = AtomicInteger()
        val releases = AtomicInteger()
        val policy = RenewingTaskWakeLock({
            if (calls.incrementAndGet() == 2) {
                entered.countDown()
                check(unblock.await(5, TimeUnit.SECONDS))
            }
        }, { releases.incrementAndGet() }, clock::schedule)
        policy.setActive(true)
        val timer = clock.timers.last()
        val renewal = Thread { timer.action() }.apply { isDaemon = true; start() }
        check(entered.await(2, TimeUnit.SECONDS))
        val finish = Thread { policy.setActive(false); finished.countDown() }.apply { isDaemon = true; start() }
        unblock.countDown()
        check(finished.await(2, TimeUnit.SECONDS))
        renewal.join(2000)
        finish.join(2000)
        clock.timers.last().action()
        check(calls.get() == 2 && releases.get() == 1 && clock.timers.last().cancelled)
    }
    test("idle terminal/virtual-screen/daemon leases never request CPU") {
        var active = false
        val registry = ExecutionLeaseRegistry { active = it }
        registry.acquire("terminal-ui:1") {}
        registry.acquire("virtual-screen-1") {}
        registry.acquire("daemon:1") {}
        check(!active && registry.count() == 3)
    }
    test("background command aggregate and finite UI work overlap without premature release") {
        var active = false
        val registry = ExecutionLeaseRegistry { active = it }
        registry.acquire("terminal-background-commands", keepCpuAwake = true) {}
        registry.acquire("finite-install", keepCpuAwake = true) {}
        registry.release("terminal-background-commands")
        check(active)
        registry.release("finite-install")
        check(!active)
    }
    test("duplicate task acquisition and release cannot leak a CPU lease") {
        var active = false
        val registry = ExecutionLeaseRegistry { active = it }
        check(registry.acquire("finite", keepCpuAwake = true) {})
        check(!registry.acquire("finite", keepCpuAwake = true) {})
        registry.release("finite")
        registry.release("finite")
        check(!active && registry.count() == 0)
    }
    test("stop drains CPU before stop callbacks; callbacks may reenter with a new task") {
        var active = false
        val registry = ExecutionLeaseRegistry { active = it }
        registry.acquire("old", keepCpuAwake = true) { registry.acquire("new", keepCpuAwake = true) {} }
        val callbacks = registry.drain()
        check(!active)
        callbacks.forEach { it() }
        check(active && registry.count() == 1)
        registry.release("new")
        check(!active)
    }
    test("old service owner cannot release successor CPU task") {
        var active = false
        val registry = ExecutionLeaseRegistry { active = it }
        registry.attachOwner(1)
        registry.acquire("old", keepCpuAwake = true) {}
        registry.release("old")
        check(registry.closeOwnerIfIdle(1))
        registry.acquire("new", keepCpuAwake = true) {}
        check(registry.drainOwner(1).isEmpty() && active)
        registry.attachOwner(2)
        registry.drainOwner(2)
        check(!active)
    }
    test("foreground start failure drains finite CPU leases and preserves fallback stop semantics") {
        var active = false
        val registry = ExecutionLeaseRegistry { active = it }
        var fallbackStopped = false
        registry.acquire("root-run", allowBoundFallback = true) { fallbackStopped = true }
        registry.acquire("finite", keepCpuAwake = true) {}
        registry.drain(startFailed = true).forEach { it() }
        check(!active && !fallbackStopped && registry.count() == 0)
    }
    println("RESULT $passed passed, 0 failed (pure JVM)")
}
