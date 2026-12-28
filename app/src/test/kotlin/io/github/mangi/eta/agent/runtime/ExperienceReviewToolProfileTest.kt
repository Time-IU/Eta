package io.github.mangi.eta.agent.runtime

import io.github.mangi.eta.agent.model.LocalToolProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ExperienceReviewToolProfileTest {
    @Test
    fun restrictiveSnapshotsCannotBeExpandedByAutoReviewSettings() {
        for (profile in listOf(LocalToolProfile.CHAT, LocalToolProfile.CODE, LocalToolProfile.PHONE)) {
            assertTrue(ExperienceReviewPolicy.tools(profile, memory = true, skills = true).isEmpty())
        }
    }

    @Test
    fun fullSnapshotStillRequiresExplicitAutoReviewSettings() {
        val profile = LocalToolProfile.FULL
        assertTrue(ExperienceReviewPolicy.tools(profile, memory = false, skills = false).isEmpty())
        assertEquals(setOf("memory_get", "memory_write"), ExperienceReviewPolicy.tools(profile, memory = true, skills = false))
        assertEquals(setOf("skills_list", "skills_read", "skills_read_resource", "skills_manage"),
            ExperienceReviewPolicy.tools(profile, memory = false, skills = true))
    }
}
