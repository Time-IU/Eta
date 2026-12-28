package io.github.mangi.eta.testsupport

import java.util.concurrent.TimeUnit

/** Notification delivery is asynchronous. Poll observable state, not an arbitrary fixed sleep. */
internal fun awaitNotificationCondition(condition: () -> Boolean) {
    val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
    while (!condition()) {
        check(System.nanoTime() < deadline) { "Timed out waiting for notification worker state" }
        Thread.sleep(5)
    }
}
