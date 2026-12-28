package io.github.mangi.eta.agent.display

import android.content.Context
import android.os.SystemClock
import io.github.mangi.eta.agent.accessibility.AgentAccessibilityService
import io.github.mangi.eta.agent.display.dashboard.AgentConfirmGuard

/** The same final-target risk decision for main, legacy canvas, owned display and raw actions. */
internal data class GuiRiskInspection(
    val observation: GuiRiskObservation, val target: String, val visible: List<String>,
    val action: String, val x: Int, val y: Int, val nodeIndex: Int?,
)

internal object GuiActionRiskGuard {
    // One larger read, never splice independently indexed trees or publish the private tail.
    fun captureTree(service: AgentAccessibilityService?, display: Int,
        read: (Int) -> AgentAccessibilityService.NodeSnapshot? = { service?.captureNodeSnapshot(it, display) },
    ): AgentAccessibilityService.NodeSnapshot? {
        val first = read(120) ?: return null
        if (!first.truncated || display <= 0) return first
        val expanded = read(360) ?: return first
        if (expanded.displayId != first.displayId || expanded.serviceToken != first.serviceToken ||
            expanded.packageName != first.packageName || expanded.windowId != first.windowId) {
            throw GuiObservationFailure("STALE_WINDOW")
        }
        return expanded
    }

    fun fromSnapshot(owner: String, runId: String, revision: Long, width: Int, height: Int,
        snapshot: AgentAccessibilityService.NodeSnapshot, sessionId: String? = null,
        manualGeneration: Long = 0, publishedLimit: Int = 120): GuiRiskObservation = GuiRiskObservation(
        owner, runId, snapshot.id, snapshot.displayId, revision, snapshot.capturedAtElapsedMs,
        width, height, snapshot.indexedNodes.map { node ->
            GuiRiskNode(node.index, node.text, node.desc, node.bounds.left, node.bounds.top,
                node.bounds.right, node.bounds.bottom, node.clickable,
                node.packageName, node.className, node.viewId, node.uniqueId, node.enabled,
                node.editable, node.focused, node.password, node.hint, node.checked, node.selected,
                node.longClickable, node.scrollable,
                listOf(node.clickTarget?.identity, node.longClickTarget?.identity, node.scrollTarget?.identity))
        }, snapshot.packageName, snapshot.windowId, sessionId, manualGeneration,
        snapshot.serviceToken, snapshot.truncated,
        publishedIndices = snapshot.nodes.take(publishedLimit.coerceIn(0, 120)).mapTo(mutableSetOf()) { it.index },
    )

    class Refresh internal constructor(
        private val original: GuiRiskObservation,
        val evidence: GuiRiskObservation,
        val snapshot: AgentAccessibilityService.NodeSnapshot,
        private val targetOnly: Boolean = false,
        val expired: Boolean = false,
    ) {
        fun target(index: Int? = null) = GuiObservationSafety.resolve(original, evidence, index, targetOnly, expired)

        fun point(x: Int, y: Int, gesture: Boolean = false): GuiObservationSafety.Point {
            if (evidence.frame == null) throw GuiObservationFailure("GUI_REFRESH_FAILED")
            return GuiObservationSafety.visualPoint(original, evidence, GuiObservationSafety.Point(x, y), gesture)
        }

        fun reviewTarget(context: Context?, action: String, match: GuiObservationSafety.Match): String? =
            reviewPoint(context, action, match.point, match.index)

        fun reviewPoint(context: Context?, action: String, point: GuiObservationSafety.Point, index: Int? = null): String? {
            val (x, y) = point
            val label = GuiRiskPolicy.target(evidence, x, y, index)
            val visible = evidence.nodes.map { it.label }.filter(String::isNotBlank).distinct()
            // Keep the original approval provenance: local refresh cannot turn pre-approval
            // evidence into a new user-visible observation or transfer a grant to another index.
            if (index == null && GuiRiskPolicy.shouldInspect(label, original.nodes.map { it.label }) &&
                !GuiRiskPolicy.shouldInspect(label, visible)) throw GuiObservationFailure("STALE_CONTENT")
            return classify(GuiRiskInspection(original, label, visible, action, x, y, index)) { review(context, it) }
        }
    }

    /** Single read-only local preflight. No action is ever retried here. */
    fun refresh(evidence: GuiRiskObservation?, owner: String, run: String, display: Int,
        revision: Long, requested: String?, width: Int, height: Int, session: String? = null,
        manual: Long = 0, focusedPackage: String? = null,
        now: () -> Long = SystemClock::elapsedRealtime,
        recapture: ((GuiVisualFrame) -> GuiVisualFrame?)? = null,
        targetOnly: Boolean = false,
        capture: () -> AgentAccessibilityService.NodeSnapshot? = {
            AgentAccessibilityService.current()?.captureNodeSnapshot(120, display)
        },
    ): Refresh {
        val start = now()
        fun expiredAt(time: Long): Boolean {
            val error = GuiRiskPolicy.validate(evidence, owner, run, display, revision, time, requested)
                ?: return false
            // Only a soft TTL miss on the exact published virtual click can enter recovery.
            if (!targetOnly || recapture != null || display <= 0 || session.isNullOrBlank() ||
                evidence == null || requested != evidence.id || focusedPackage != evidence.packageName ||
                GuiRiskPolicy.validate(evidence.copy(validityMs = GuiRiskPolicy.HARD_LIMIT_MS),
                    owner, run, display, revision, time, requested) != null) throw GuiObservationFailure(error)
            return true
        }
        expiredAt(start)
        val old = requireNotNull(evidence)
        if (session != old.sessionId || manual != old.manualGeneration || width != old.width || height != old.height ||
            focusedPackage != null && focusedPackage != old.packageName) throw GuiObservationFailure("STALE_WINDOW")
        val frame = recapture?.let { read ->
            val previous = old.frame ?: throw GuiObservationFailure("GUI_REFRESH_FAILED")
            read(previous) ?: throw GuiObservationFailure("GUI_REFRESH_FAILED")
        }
        val snap = capture() ?: throw GuiObservationFailure("GUI_REFRESH_FAILED")
        val end = now()
        if (snap.capturedAtElapsedMs !in start..end || end - snap.capturedAtElapsedMs > 2_000L ||
            end < start) {
            throw GuiObservationFailure("STALE_OBSERVATION")
        }
        val expired = expiredAt(end)
        val live = fromSnapshot(owner, run, revision, width, height, snap, session, manual).copy(frame = frame)
        when {
            recapture != null -> GuiObservationSafety.verifyFrame(old, live, start, end)
            targetOnly -> GuiObservationSafety.verifyNodeSnapshot(old, live)
            else -> GuiObservationSafety.verifyNodes(old, live)
        }
        return Refresh(old, live, snap, targetOnly, expired)
    }

    /** Legacy risk-classification adapter. A null risk decision alone is NOT input
     * authorization. Drivers must use refresh + target + reviewTarget. */
    fun inspect(context: Context?, evidence: GuiRiskObservation?, owner: String, runId: String,
        displayId: Int, revision: Long, x: Int, y: Int, action: String,
        requestedId: String? = null, index: Int? = null,
        nowMs: Long = SystemClock.elapsedRealtime(),
        capture: () -> AgentAccessibilityService.NodeSnapshot? = {
            AgentAccessibilityService.current()?.captureNodeSnapshot(120, displayId)
        },
        reviewer: (GuiRiskInspection) -> String? = { review(context, it) },
    ): String? {
        val invalid = GuiRiskPolicy.validate(evidence, owner, runId, displayId, revision,
            nowMs, requestedId)
        if (invalid != null) return failure(invalid, "目标观察缺失、已过期或不属于本次运行/画布；请先重新观察")
        val current = requireNotNull(evidence)
        val target = try {
            GuiRiskPolicy.target(current, x, y, index)
        } catch (error: IllegalArgumentException) {
            return failure("INVALID_COORDINATES", "目标坐标不在本次观察内")
        } catch (error: IllegalStateException) {
            return failure("INVALID_NODE_INDEX", "目标节点不在本次观察内")
        }
        // Coordinates cannot inherit a previous window's text even within the TTL.
        val live = capture()
        if (live != null && (live.displayId != displayId ||
            (current.packageName.isNotBlank() && live.packageName != current.packageName) ||
            (current.windowId != null && live.windowId != current.windowId))) {
            return failure("STALE_WINDOW", "目标窗口已变化，请重新观察")
        }
        val visible = (live?.nodes?.map { listOf(it.text, it.desc).filter(String::isNotBlank).distinct().joinToString(" ") }
            ?: current.nodes.map { it.label }).filter(String::isNotBlank).distinct()
        if (live != null) {
            val liveEvidence = current.copy(nodes = live.nodes.map {
                GuiRiskNode(it.index, it.text, it.desc, it.bounds.left, it.bounds.top,
                    it.bounds.right, it.bounds.bottom, it.clickable)
            })
            val observedNode = index?.let { wanted -> current.nodes.firstOrNull { it.index == wanted } }
            val liveIndex = observedNode?.let { before -> liveEvidence.nodes.singleOrNull { after ->
                before.left == after.left && before.top == after.top && before.right == after.right &&
                    before.bottom == after.bottom && before.label == after.label
            }?.index }
            if ((index != null && liveIndex == null) || GuiRiskPolicy.target(liveEvidence, x, y, liveIndex) != target) {
                return failure("STALE_CONTENT", "目标控件已变化，请重新观察；未重放旧坐标")
            }
        }
        return classify(GuiRiskInspection(current, target, visible, action, x, y, index), reviewer)
    }

    private fun classify(request: GuiRiskInspection, reviewer: (GuiRiskInspection) -> String?): String? =
        if (GuiRiskPolicy.shouldInspect(request.target, request.visible)) reviewer(request) else null

    private fun review(context: Context?, request: GuiRiskInspection): String? {
        val current = request.observation
        val displayKey = approvalDisplayIdentity(current.displayId, current.sessionId, current.routeRevision)
        val operation = org.json.JSONObject().put("action", request.action).put("x", request.x).put("y", request.y)
            .put("package", current.packageName).put("window", current.windowId ?: org.json.JSONObject.NULL)
            .put("node_index", request.nodeIndex ?: org.json.JSONObject.NULL).put("target", request.target).toString()
        return synchronized(AgentConfirmGuard) {
            AgentConfirmGuard.remember(emptyList(), request.visible, current.runId, current.id, displayKey,
                capturedAtElapsedMs = current.capturedAtMs)
            try {
                AgentConfirmGuard.inspect(context, request.target, request.action, current.runId, current.id, displayKey, operation)
                    ?.let(AgentConfirmGuard::blockedResult)
            } finally {
                AgentConfirmGuard.remember(emptyList(), emptyList())
            }
        }
    }

    private fun failure(code: String, message: String): String =
        org.json.JSONObject().put("ok", false).put("code", code).put("message", message).toString()
}
