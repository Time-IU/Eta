package io.github.mangi.eta.agent.model.format

import io.github.mangi.eta.agent.model.provider.AgentModelClient
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FileRequestPreviewTest {
    @Test fun traceIncludesOnlyRequestedChangeNotPathOrResult() {
        val call = AgentModelClient.ToolCall(
            "1", "edit_file",
            """{"path":"private/file","old_text":"heading\nold","new_text":"heading\nnew","replace_all":true}""",
        )
        val formatter = AgentTraceFormatter()
        assertEquals("edit-all\n  heading\n- old\n+ new", formatter.displayCommand(call))
        assertFalse(formatter.summarizeArguments(call).contains("private/file"))
    }

    @Test fun appendIsBoundedAndSensitiveInputsAreWithheld() {
        val args = JSONObject().put("path", "notes").put("append", true).put("content", "line\n".repeat(5000))
        val preview = requireNotNull(FileRequestPreview.create("write_file", args.toString()))
        assertTrue(preview.startsWith("append\n+ line") && preview.endsWith("…") && preview.lines().size <= 26)
        args.put("content", "Authorization: Bearer value")
        assertNull(FileRequestPreview.create("write_file", args.toString()))
        args.put("path", "/home/.env").put("content", "private")
        assertNull(FileRequestPreview.create("write_file", args.toString()))
        assertNull(FileRequestPreview.create("edit_file", "{}"))
        assertNull(FileRequestPreview.create("read_file", args.toString()))
    }
}
