package io.github.mangi.eta.agent.phone

internal data class OneShotAlarmRecord(
    val id: Long, val hour: Int, val minute: Int, val enabled: Boolean, val repeatMask: Int?,
)

internal object OneShotAlarmVerification {
    fun hasEnabledTime(rows: List<OneShotAlarmRecord>, hour: Int, minute: Int): Boolean =
        rows.any { it.enabled && it.hour == hour && it.minute == minute }

    fun ids(rows: List<OneShotAlarmRecord>): Set<Long>? = rows.map { it.id }.toSet()
        .takeIf { ids -> ids.size == rows.size && ids.all { it > 0L } }

    fun verified(before: Set<Long>, returnedId: Long, after: List<OneShotAlarmRecord>, hour: Int, minute: Int): Boolean {
        val afterIds = ids(after) ?: return false
        if (returnedId in before || afterIds - before != setOf(returnedId)) return false
        return after.single { it.id == returnedId }.let {
            it.enabled && it.hour == hour && it.minute == minute && it.repeatMask == 0
        }
    }
}
