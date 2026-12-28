package io.github.mangi.eta.agent.display

/** Per executor. A round trip can adjust the NEXT observation, never extend itself.
 * No caller supplied timestamps. An observe-success is not an action-success. */
internal class GuiTurnGuard {
    private var publishedAt: Long? = null
    private var failures = 0
    @Volatile var validityMs = 30_000L
        private set
    @get:Synchronized val stopped: Boolean get() = failures >= 3

    @Synchronized fun published(now: Long) { publishedAt = now }

    @Synchronized fun startAction(now: Long) {
        val start = publishedAt ?: return
        publishedAt = null
        if (start < 0 || start > now) return
        val latency = (now - start).coerceAtMost(GuiRiskPolicy.HARD_LIMIT_MS)
        validityMs = (latency + latency / 2 + 5_000L)
            .coerceIn(GuiRiskPolicy.MAX_AGE_MS, GuiRiskPolicy.HARD_LIMIT_MS)
    }

    @Synchronized fun finishAction(ok: Boolean, code: String) {
        if (stopped) return
        if (ok) failures = 0
        else if (code.startsWith("STALE_") || (failures > 0 && code == "NO_OBSERVATION") ||
            code in setOf("IDENTITY_CHANGED",
                "SERVICE_RECONNECTED", "INVALID_NODE_INDEX", "GUI_REFRESH_FAILED")) failures++
    }
}

internal class GuiObservationFailure(val code: String) : IllegalStateException(code)

/** A digest of the actual attached frame, never a model-supplied timestamp or image. */
internal class GuiVisualFrame private constructor(
    val sequence: Long, val capturedAtMs: Long, val digest: String,
) {
    companion object {
        fun capture(sequence: Long, capturedAtMs: Long, encoded: String): GuiVisualFrame? {
            if (sequence <= 0 || capturedAtMs < 0 || encoded.isBlank()) return null
            val bytes = java.security.MessageDigest.getInstance("SHA-256").digest(encoded.toByteArray())
            return GuiVisualFrame(sequence, capturedAtMs, java.util.Base64.getEncoder().encodeToString(bytes))
        }
    }
}

/** Compare only immutable values, never retain live Binder nodes or fall back to a nearby hit. */
internal object GuiObservationSafety {
    data class Point(val x: Int, val y: Int)
    data class Match(val index: Int, val point: Point, val recovered: Boolean = false)

    fun sameWindow(old: GuiRiskObservation, live: GuiRiskObservation): Boolean =
        old.owner == live.owner && old.runId == live.runId && old.routeRevision == live.routeRevision &&
            old.displayId == live.displayId && old.sessionId == live.sessionId &&
            old.manualGeneration == live.manualGeneration && old.width == live.width && old.height == live.height &&
            old.packageName.isNotBlank() && old.packageName == live.packageName &&
            old.windowId != null && old.windowId >= 0 && old.windowId == live.windowId &&
            old.serviceToken != null && old.serviceToken == live.serviceToken

    fun verifyNodeSnapshot(old: GuiRiskObservation, live: GuiRiskObservation) {
        if (!sameWindow(old, live)) throw GuiObservationFailure("STALE_WINDOW")
        if (old.id == live.id || old.truncated || live.truncated || old.nodes.isEmpty() || live.nodes.isEmpty()) {
            throw GuiObservationFailure("STALE_CONTENT")
        }
    }

    fun verifyNodes(old: GuiRiskObservation, live: GuiRiskObservation) {
        verifyNodeSnapshot(old, live)
        if (old.nodes.size != live.nodes.size || old.nodes.indices.any {
                old.nodes[it].copy(index = live.nodes[it].index) != live.nodes[it]
            }) throw GuiObservationFailure("STALE_CONTENT")
    }

    fun verifyFrame(old: GuiRiskObservation, live: GuiRiskObservation, start: Long, end: Long) {
        if (!sameWindow(old, live)) throw GuiObservationFailure("STALE_WINDOW")
        val before = old.frame ?: throw GuiObservationFailure("GUI_REFRESH_FAILED")
        val after = live.frame ?: throw GuiObservationFailure("GUI_REFRESH_FAILED")
        if (old.id == live.id || after.capturedAtMs <= before.capturedAtMs ||
            !CanvasReviewSafety.freshFrame(after.sequence, after.capturedAtMs, live.manualGeneration,
                before.sequence, start, old.manualGeneration, end)) throw GuiObservationFailure("STALE_OBSERVATION")
        if (before.digest != after.digest) throw GuiObservationFailure("STALE_CONTENT")
    }

    // Coordinates belong to the image, not the nearest accessibility node. Labels are
    // additional risk evidence; a new or disappearing label must not change the decision.
    fun visualPoint(old: GuiRiskObservation, live: GuiRiskObservation, point: Point, gesture: Boolean): Point {
        val (x, y) = point
        if (x !in 0 until live.width || y !in 0 until live.height) throw GuiObservationFailure("INVALID_COORDINATES")
        if (!gesture) {
            fun labels(tree: GuiRiskObservation) = tree.nodes.filter { it.contains(x, y) }
                .map { it.label }.filter(String::isNotBlank).distinct()
            val hits = labels(live)
            if (hits.size > 1 || hits != labels(old)) throw GuiObservationFailure("STALE_CONTENT")
        }
        return point
    }

    // Bounds and index are not disambiguators: two identical rows remain ambiguous.
    private fun unique(tree: GuiRiskObservation, target: GuiRiskNode): GuiRiskNode {
        val match = tree.nodes.singleOrNull {
            if (target.uniqueId.isNotBlank()) it.uniqueId == target.uniqueId
            else it.packageName == target.packageName && it.className == target.className &&
                it.viewId == target.viewId && it.text == target.text && it.description == target.description &&
                it.hint == target.hint
        } ?: throw GuiObservationFailure("STALE_CONTENT")
        if (!match.enabled || match.packageName != tree.packageName || match.className.isBlank() ||
            (match.label.isBlank() && match.uniqueId.isBlank() && match.viewId.isBlank() && match.hint.isBlank()) ||
            match.text.length >= 120 || match.description.length >= 120 || match.hint.length >= 60 ||
            match.actionTargets.filterNotNull().any { it.windowId != tree.windowId || it.packageName != tree.packageName }) {
            throw GuiObservationFailure("STALE_CONTENT")
        }
        return match
    }

    private val permission = Regex("权限|權限|允许|允許|授权|授權|permission|allow|grant|packageinstaller", RegexOption.IGNORE_CASE)

    // Recovery permits translation, not resizing, changed state, or a different action ancestor.
    private fun GuiRiskNode.semantic() = copy(index = 0, left = 0, top = 0,
        right = right - left, bottom = bottom - top)

    private fun verifyRecovery(old: GuiRiskObservation, live: GuiRiskObservation, before: GuiRiskNode) {
        val action = before.actionTargets.firstOrNull()
        if (old.displayId <= 0 || old.sessionId.isNullOrBlank() || before.label.isBlank() ||
            !before.clickable || before.editable || action == null || action.password ||
            action.text != before.text || action.description != before.description ||
            action.className != before.className || action.uniqueId != before.uniqueId || action.viewId != before.viewId ||
            permission.containsMatchIn(old.packageName) || old.nodes.any {
                it.password || permission.containsMatchIn("${it.label} ${it.hint} ${it.viewId}")
            } || old.nodes.map { it.semantic() } != live.nodes.map { it.semantic() } ||
            GuiRiskPolicy.shouldInspect(before.label, old.nodes.map { it.label })) {
            throw GuiObservationFailure("STALE_CONTENT")
        }
    }

    fun resolve(old: GuiRiskObservation, live: GuiRiskObservation, index: Int?, targetOnly: Boolean = false,
        expired: Boolean = false): Match {
        if (targetOnly && index != null) verifyNodeSnapshot(old, live) else verifyNodes(old, live)
        val before = if (index != null) {
            old.nodes.singleOrNull { it.index == index && old.publishedIndices?.contains(index) != false }
                ?: throw GuiObservationFailure("INVALID_NODE_INDEX")
        } else old.nodes.singleOrNull { it.focused && it.editable } ?: throw GuiObservationFailure("STALE_CONTENT")
        unique(old, before)
        val after = unique(live, before)
        val changed = before.copy(index = after.index) != after
        val recovered = expired || changed && targetOnly
        if (recovered && (!targetOnly || index == null || before.semantic() != after.semantic()) ||
            changed && !targetOnly || live.nodes.count { it.index == after.index } != 1) {
            throw GuiObservationFailure("STALE_CONTENT")
        }
        if (recovered) verifyRecovery(old, live, before)
        val x = after.left + (after.right - after.left) / 2
        val y = after.top + (after.bottom - after.top) / 2
        if (!after.contains(x, y) || x !in 0 until live.width || y !in 0 until live.height) {
            throw GuiObservationFailure("INVALID_COORDINATES")
        }
        if (targetOnly) {
            // Only unrelated changes are tolerable. Check overlapping controls, descendants,
            // and existing risk classification before using any newly captured node handle.
            fun neighborhood(tree: GuiRiskObservation, node: GuiRiskNode) = tree.nodes.filter {
                it.right > node.left && it.left < node.right && it.bottom > node.top && it.top < node.bottom
            }.map {
                if (recovered) it.copy(index = 0, left = it.left - node.left, right = it.right - node.left,
                    top = it.top - node.top, bottom = it.bottom - node.top) else it.copy(index = 0)
            }.groupingBy { it }.eachCount()
            val earlierLabel = GuiRiskPolicy.target(old, before.left + (before.right - before.left) / 2,
                before.top + (before.bottom - before.top) / 2, before.index)
            val currentLabel = GuiRiskPolicy.target(live, x, y, after.index)
            if (neighborhood(old, before) != neighborhood(live, after) || earlierLabel != currentLabel ||
                GuiRiskPolicy.shouldInspect(earlierLabel, old.nodes.map { it.label }) !=
                GuiRiskPolicy.shouldInspect(currentLabel, live.nodes.map { it.label })) {
                throw GuiObservationFailure("STALE_CONTENT")
            }
        }
        return Match(after.index, Point(x, y), recovered)
    }
}
