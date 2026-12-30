package io.github.mangi.eta.agent.voice

import java.util.UUID

internal enum class LockedWriteSkill(val key: String) {
    TODO("skill_create_local_todo"), ALARM("skill_create_one_shot_alarm"), TIMER("skill_start_local_timer"),
    CONTROL("skill_daily_controls"),
}

internal data class LockedWriteRevision(
    val speaker: Long, val optIns: Map<LockedWriteSkill, Long>, val filtered: Boolean = true,
) {
    // A non-filtered capture is allowed only when the filter was already off before wake.
    fun acceptsCommand(verified: Long?): Boolean = if (filtered) verified == speaker else verified == null

    fun permits(skill: LockedWriteSkill, current: LockedWriteRevision): Boolean =
        speaker == current.speaker && filtered == current.filtered && optIns[skill]?.let { it == current.optIns[skill] } == true

    fun unchangedOptIns(current: LockedWriteRevision): LockedWriteRevision? =
        copy(optIns = optIns.filterKeys { permits(it, current) }).takeIf { it.optIns.isNotEmpty() }
}

/** Same-process main-thread handoff. The cross-process broadcast carries only an opaque ID. */
internal class LockedWriteWakeProofs(private val now: () -> Long) {
    private data class Pending(val id: String, val revision: LockedWriteRevision, val expires: Long)
    private var pending: Pending? = null

    fun offer(revision: LockedWriteRevision?): String? {
        pending = revision?.let { Pending(UUID.randomUUID().toString(), it, now() + 5_000L) }
        return pending?.id
    }

    fun take(id: String?): LockedWriteRevision? {
        val entry = pending?.takeIf { it.id == id } ?: return null
        pending = null
        return entry.revision.takeIf { now() < entry.expires }
    }
}

/** Consumed at the store boundary, including on denial. Never persisted or reused. */
internal class LockedWritePermit(
    private val wake: LockedWriteRevision,
    private val commandSpeakerRevision: Long?,
    private val skill: LockedWriteSkill,
) {
    private var unused = true

    fun take(current: LockedWriteRevision, previewComplete: Boolean, allowed: () -> Boolean): Boolean {
        if (!unused) return false
        unused = false
        return previewComplete && wake.permits(skill, current) && wake.acceptsCommand(commandSpeakerRevision) && allowed()
    }
}
