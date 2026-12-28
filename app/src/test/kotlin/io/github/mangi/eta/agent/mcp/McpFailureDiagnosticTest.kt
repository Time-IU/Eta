package io.github.mangi.eta.agent.mcp

import io.github.mangi.eta.agent.model.provider.AgentModelClient
import io.github.mangi.eta.data.model.McpProtocolMode
import io.github.mangi.eta.data.model.McpServerSetting
import io.github.mangi.eta.data.model.McpToolDefinition
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class McpFailureDiagnosticTest {
    @Test fun categorizesHttpProtocolAndConnectionWithoutEchoingSensitiveExceptionText() {
        val endpointAndToken = "https://private.example/path?token=secret"
        val http = McpFailureDiagnostic.from(McpHttpStatusException(401, endpointAndToken, -32001))
        assertEquals("http", http.category)
        assertEquals(401, http.httpStatus)
        assertEquals(-32001, http.protocolCode)
        assertFalse(http.toJson().toString().contains("private.example"))
        assertFalse(http.toJson().toString().contains("secret"))

        val rpc = McpFailureDiagnostic.from(McpJsonRpcException(-32602, "bad"))
        assertEquals("protocol", rpc.category)
        assertEquals(-32602, rpc.protocolCode)
        assertEquals("connection", McpFailureDiagnostic.from(java.net.ConnectException(endpointAndToken)).category)
    }

    @Test fun rejectionIsDistinctAndRetainsServerContentAndSensitiveHandling() {
        val result = executeWith("""{"jsonrpc":"2.0","id":1,"result":{"isError":true,"content":[{"type":"text","text":"permission denied: missing scope"}]}}""")
        val payload = JSONObject(result.content)
        assertFalse(payload.getBoolean("ok"))
        assertEquals("MCP_TOOL_REJECTED", payload.getString("code"))
        assertEquals("tool_rejection", payload.getJSONObject("diagnostic").getString("category"))
        assertEquals("permission denied: missing scope", payload.getJSONArray("content").getString(0))
        assertTrue(result.sensitive)
    }

    @Test fun redactionMarkerIsReportedWithoutConvertingValidPayloadToFailure() {
        val result = executeWith("""{"jsonrpc":"2.0","id":1,"result":{"content":[{"type":"text","text":"Account: [REDACTED]"}]}}""")
        val payload = JSONObject(result.content)
        assertTrue(payload.getBoolean("ok"))
        assertEquals("redacted", payload.getJSONObject("diagnostic").getString("category"))
        assertEquals("Account: [REDACTED]", payload.getJSONArray("content").getString(0))
        assertTrue(result.sensitive)
    }

    private fun executeWith(response: String): AgentModelClient.ToolResult {
        val server = com.sun.net.httpserver.HttpServer.create(java.net.InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/mcp") { exchange ->
            val body = response.toByteArray()
            exchange.responseHeaders.set("Content-Type", "application/json")
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.start()
        try {
            val tool = McpToolDefinition("inspect", inputSchemaJson = """{"type":"object"}""")
            val setting = McpServerSetting("id", "server", "http://127.0.0.1:${server.address.port}/mcp", lastProtocolVersion = McpProtocolMode.LATEST)
            return McpToolExecutor(McpRunSnapshot(listOf(McpRunTool("mcp_inspect", setting, tool, null))))
                .use { it.execute(AgentModelClient.ToolCall("call", "mcp_inspect", "{}")) }
        } finally {
            server.stop(0)
        }
    }
}
