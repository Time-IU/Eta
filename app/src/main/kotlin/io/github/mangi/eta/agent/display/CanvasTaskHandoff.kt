package io.github.mangi.eta.agent.display

import android.app.TaskInfo
import android.os.SystemClock
import android.view.Display
import org.json.JSONObject
import org.lsposed.hiddenapibypass.HiddenApiBypass

/** Exact task identity only. A package/launcher match is never a migration receipt. */
internal object CanvasTaskHandoff {
    fun move(displayId: Int): JSONObject = runCatching {
        require(displayId > 0) { "INVALID_DISPLAY" }
        HiddenApiBypass.addHiddenApiExemptions("Landroid/app/ActivityTaskManager", "Landroid/app/IActivityTaskManager")
        val type = Class.forName("android.app.ActivityTaskManager")
        val service = type.getMethod("getService").invoke(null) ?: error("ATM_UNAVAILABLE")
        handoff(service, displayId, SystemClock::elapsedRealtime, Thread::sleep)
    }.getOrElse { error -> JSONObject().put("ok", false).put("verified", false)
        .put("code", error.message?.takeIf { it.matches(Regex("[A-Z_]+")) } ?: "HANDOFF_UNAVAILABLE")
        .put("requires_observation", true) }

    data class Snapshot(val tasks: List<CanvasReviewSafety.Task>, val rootTaskIds: Map<Int, Int>)

    fun taskQueryMethod(type: Class<*>): java.lang.reflect.Method {
        val int = Integer.TYPE
        val bool = java.lang.Boolean.TYPE
        for (params in listOf(arrayOf(int, bool, bool, int), arrayOf(int, bool, bool), arrayOf(int))) {
            type.methods.firstOrNull {
                it.name == "getTasks" && it.parameterTypes.contentEquals(params) &&
                    List::class.java.isAssignableFrom(it.returnType)
            }?.let { return it }
        }
        error("TASK_QUERY_UNAVAILABLE")
    }

    private fun Any.intField(name: String): Int? = runCatching {
        javaClass.getField(name).getInt(this)
    }.getOrNull()

    fun snapshot(service: Any, displayId: Int, taskType: Class<*>): Snapshot {
        val get = taskQueryMethod(service.javaClass)
        val raw = when (get.parameterCount) {
            1 -> get.invoke(service, 60)
            3 -> get.invoke(service, 60, false, false)
            else -> get.invoke(service, 60, false, false, Display.INVALID_DISPLAY)
        } as? List<*> ?: error("TASK_QUERY_UNAVAILABLE")
        val roots = runCatching {
            service.javaClass.getMethod("getAllRootTaskInfosOnDisplay", Integer.TYPE)
                .invoke(service, displayId) as? List<*>
        }.getOrNull().orEmpty()
        val mapping = mutableMapOf<Int, MutableSet<Int>>()
        for (root in roots.filterNotNull()) {
            val id = root.intField("taskId")?.takeIf { it > 0 } ?: continue
            if (root.intField("displayId")?.let { it != displayId } == true) continue
            val children = runCatching {
                root.javaClass.getField("childTaskIds").get(root) as? IntArray
            }.getOrNull()
            mapping.getOrPut(id) { mutableSetOf() }.add(id)
            children?.forEach { mapping.getOrPut(it) { mutableSetOf() }.add(id) }
        }
        val rootTaskIds = mutableMapOf<Int, Int>()
        val tasks = raw.filterNotNull().filter(taskType::isInstance).mapNotNull { task ->
            val id = task.intField("taskId") ?: return@mapNotNull null
            val display = task.intField("displayId") ?: return@mapNotNull null
            val visible = runCatching { task.javaClass.getField("isVisible").getBoolean(task) }.getOrDefault(false)
            if (display == displayId) {
                val candidates = mapping[id].orEmpty().toMutableSet()
                task.intField("rootTaskId")?.takeIf { it > 0 }?.let(candidates::add)
                // An unknown organizer parent is not evidence against an explicit root mapping.
                if (candidates.isEmpty() && task.intField("parentTaskId") == -1) candidates.add(id)
                require(id !in rootTaskIds) { "ROOT_TASK_IDENTITY_UNAVAILABLE" }
                rootTaskIds[id] = candidates.singleOrNull() ?: -1
            }
            CanvasReviewSafety.Task(id, display, visible)
        }
        return Snapshot(tasks, rootTaskIds)
    }

    fun handoff(service: Any, displayId: Int, now: () -> Long, sleep: (Long) -> Unit,
        taskType: Class<*> = TaskInfo::class.java,
    ): JSONObject {
        require(displayId > 0) { "INVALID_DISPLAY" }
        val first = snapshot(service, displayId, taskType)
        val task = CanvasReviewSafety.currentTask(first.tasks, displayId) ?: error("VISIBLE_TASK_UNAVAILABLE")
        val rootTaskId = first.rootTaskIds[task.id]?.takeIf { it > 0 } ?: error("ROOT_TASK_IDENTITY_UNAVAILABLE")
        val second = snapshot(service, displayId, taskType)
        require(CanvasReviewSafety.currentTask(second.tasks, displayId)?.id == task.id &&
            second.rootTaskIds[task.id] == rootTaskId) { "HANDOFF_TASK_CHANGED" }
        service.javaClass.getMethod("moveRootTaskToDisplay", Int::class.javaPrimitiveType, Int::class.javaPrimitiveType)
            .invoke(service, rootTaskId, Display.DEFAULT_DISPLAY)
        val until = now() + 1800L
        while (now() < until) {
            if (CanvasReviewSafety.migrated(task.id, snapshot(service, displayId, taskType).tasks)) return JSONObject()
                .put("ok", true).put("task_id", task.id).put("source_display_id", displayId)
                .put("target_display_id", Display.DEFAULT_DISPLAY).put("verified", true)
            sleep(40L)
        }
        error("HANDOFF_UNCONFIRMED")
    }
}
