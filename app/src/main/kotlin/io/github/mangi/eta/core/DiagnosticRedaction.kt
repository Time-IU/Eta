package io.github.mangi.eta.core

/** Best effort for legacy and current records. Drop the whole line, including quoted or spaced values. */
internal object DiagnosticRedaction {
    private val sensitive = Regex(
        """(?i)authorization|cookie|bearer\s|api[ _-]?key|access[ _-]?key|token|password|passwd|secret|credential|session[ _-]?id|private[ _-]?key|密码|密碼|验证码|驗證碼|密钥|金鑰|口令|令牌|(?:sk-|ghp_|github_pat_|AIza)[\w-]{5,}|eyJ[\w-]+\.[\w-]+|[a-z0-9+/=_-]{80}|data:image/|content://|https?://[^\s]*[?@]|[\w.+-]{1,64}@[\w.-]{1,255}\.[a-z]+|\b1[3-9]\d{9}\b""",
    )

    fun text(value: String): String {
        var privateBlock = false
        return value.lineSequence().joinToString("\n") { line ->
            if ("-----BEGIN" in line) privateBlock = true
            val hidden = privateBlock || line.length > 8192 || sensitive.containsMatchIn(line)
            if ("-----END" in line) privateBlock = false
            if (hidden) "[redacted]" else line
        }
    }
}
