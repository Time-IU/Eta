package io.github.mangi.eta.agent.display

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@Suppress("UNUSED_PARAMETER")
class CanvasTaskHandoffTest {
    class Leaf(
        @JvmField val taskId: Int = 99,
        @JvmField val displayId: Int = 3,
        @JvmField val isVisible: Boolean = true,
        @JvmField val rootTaskId: Int = -1,
        @JvmField val parentTaskId: Int = -1,
    )
    class Root(@JvmField val taskId: Int, @JvmField val childTaskIds: IntArray = intArrayOf(99))
    class Service {
        var source = Leaf()
        var receipt = Leaf(displayId = 0)
        var moved: Int? = null
        var reads = 0
        var roots: (Int) -> List<Root> = { listOf(Root(77)) }
        fun getTasks(count: Int): List<Leaf> = error("wrong overload")
        fun getTasks(count: Int, x: Boolean, y: Boolean): List<Leaf> = error("wrong overload")
        fun getTasks(count: Int, x: Int, y: Boolean, display: Int): List<Leaf> = error("wrong type")
        fun getTasks(count: Int, x: Boolean, y: Boolean, display: Int): List<Leaf> {
            reads++
            return listOf(if (moved == null) source else receipt)
        }
        fun getAllRootTaskInfosOnDisplay(display: Int) = roots(reads)
        fun moveRootTaskToDisplay(id: Int, display: Int) { moved = id }
    }

    private fun move(service: Service): Boolean {
        var clock = 0L
        return runCatching {
            CanvasTaskHandoff.handoff(service, 3, { clock }, { clock += it }, Leaf::class.java).getBoolean("verified")
        }.getOrDefault(false)
    }

    @Test fun unknownOrganizerParentDoesNotOverrideAReliableRootMapping() {
        val service = Service()
        assertTrue(move(service))
        assertEquals(77, service.moved)
    }

    @Test fun conflictsChangedRootAndIntermediateParentCannotMove() {
        val cases = listOf(
            Service().apply { roots = { listOf(Root(77), Root(78)) } },
            Service().apply { roots = { listOf(Root(77 + it)) } },
            Service().apply { source = Leaf(rootTaskId = 78) },
            Service().apply { source = Leaf(parentTaskId = 11); roots = { emptyList() } },
        )
        for (service in cases) {
            assertTrue(!move(service))
            assertNull(service.moved)
        }
    }

    @Test fun deniedOptionalQueryKeepsExplicitIdentityButNotWrongReceipt() {
        val service = Service().apply { source = Leaf(rootTaskId = 77); roots = { throw SecurityException() } }
        assertTrue(move(service))
        for (leaf in listOf(Leaf(77, 0), Leaf(99, 0, false), Leaf())) {
            val wrong = Service().apply { receipt = leaf }
            assertTrue(!move(wrong))
            assertEquals(77, wrong.moved)
        }
    }
}
