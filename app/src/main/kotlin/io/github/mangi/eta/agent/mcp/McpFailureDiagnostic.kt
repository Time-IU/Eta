package io.github.mangi.eta.agent.mcp

import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import io.github.mangi.eta.R
import io.github.mangi.eta.core.AppStrings
import org.json.JSONObject

/** Safe, stable MCP call diagnostics. Never includes exception text, endpoint, or credentials. */
internal object McpFailureDiagnostic {
    data class Detail(val category: String, val code: String, val message: String, val httpStatus: Int? = null, val protocolCode: Int? = null) {
        fun toJson(): JSONObject = JSONObject()
            .put("category", category)
            .put("code", code)
            .put("message", message)
            .also { json -> httpStatus?.let { json.put("http_status", it) }; protocolCode?.let { json.put("protocol_code", it) } }
    }

    fun from(failure: Throwable): Detail {
        val chain = generateSequence(failure) { it.cause }.take(12).toList()
        val http = chain.filterIsInstance<McpHttpStatusException>().firstOrNull()
        if (http != null) return Detail(
            category = "http", code = "MCP_HTTP_${http.code}",
            message = AppStrings.get(R.string.mcp_diag_http, "MCP 服务器返回 HTTP ${http.code}；请检查服务状态、接口路径和访问权限。", http.code),
            httpStatus = http.code, protocolCode = http.jsonRpcCode,
        )
        val rpc = chain.filterIsInstance<McpJsonRpcException>().firstOrNull()
        if (rpc != null) return Detail(
            category = "protocol", code = "MCP_PROTOCOL_ERROR",
            message = AppStrings.get(R.string.mcp_diag_protocol, "MCP JSON-RPC 协议返回错误（code=${rpc.code}）；请检查服务器协议兼容性。", rpc.code),
            protocolCode = rpc.code,
        )
        if (chain.any { it is UnknownHostException || it is ConnectException || it is SocketTimeoutException }) {
            return Detail("connection", "MCP_CONNECTION_FAILED", AppStrings.get(R.string.mcp_diag_connection, "无法连接 MCP 服务器；请检查网络、地址和服务是否可达。"))
        }
        if (chain.any { it is IOException }) {
            return Detail("protocol", "MCP_INVALID_RESPONSE", AppStrings.get(R.string.mcp_diag_invalid_response, "MCP 响应无法读取或不符合预期协议格式。"))
        }
        return Detail("protocol", "MCP_CALL_FAILED", AppStrings.get(R.string.mcp_diag_unknown, "MCP 调用未能完成；未取得可分类的服务器响应。"))
    }

    fun containsRedactionMarker(text: String): Boolean = REDACTION_MARKER.containsMatchIn(text)

    private val REDACTION_MARKER = Regex("(?i)(\\bredacted\\b|脱敏|已隐藏|已遮蔽)")
}
