package io.github.mangi.eta.agent.github

import android.content.Context
import io.github.mangi.eta.agent.device.BoundedRootCommandExecutor
import io.github.mangi.eta.agent.terminal.LinuxDistribution
import io.github.mangi.eta.agent.terminal.LinuxExecutionBackend
import io.github.mangi.eta.agent.terminal.linux.LinuxEnvironmentPaths
import io.github.mangi.eta.core.AndroidAgentLogger
import java.io.File
import java.io.IOException
import java.util.Base64

/** PRoot uses the app's identity; only the independent chroot uses its existing Root path. */
internal object GitHubTerminalSync {
    data class Result(
        val synced: List<String> = emptyList(),
        val skipped: List<String> = emptyList(),
        val error: String? = null,
    )

    private val executor = BoundedRootCommandExecutor(AndroidAgentLogger)

    @Synchronized
    fun sync(context: Context, login: String, token: String): Result {
        if (!login.matches(Regex("[A-Za-z0-9-]{1,39}"))) return Result(error = "GitHub 用户名格式无效")
        val credentials = "https://x-access-token:$token@github.com\n"
        val hosts = "github.com:\n    user: $login\n    oauth_token: $token\n    git_protocol: https\n"
        return forEnvironments(context, includeInactive = false) { backend, rootfs ->
            when (backend) {
                LinuxExecutionBackend.PROOT -> {
                    val ghInstalled = listOf("usr/bin/gh", "usr/local/bin/gh").any { File(rootfs, it).canExecute() }
                    ProotGitHubCredentials(context.filesDir.toPath(), rootfs.toPath())
                        .write(login, credentials, hosts.takeIf { ghInstalled })
                    null
                }
                LinuxExecutionBackend.CHROOT -> executeChroot(chrootSyncScript(rootfs, login, credentials, hosts))
            }
        }
    }

    @Synchronized
    fun clear(context: Context): Result = forEnvironments(context, includeInactive = true) { backend, rootfs ->
        when (backend) {
            LinuxExecutionBackend.PROOT -> {
                ProotGitHubCredentials(context.filesDir.toPath(), rootfs.toPath()).clear()
                null
            }
            LinuxExecutionBackend.CHROOT -> {
                val home = File(rootfs, "root").absolutePath
                executeChroot("set -e\nrm -f ${quote("$home/.git-credentials")} ${quote("$home/.config/gh/hosts.yml")}\n")
            }
        }
    }

    private fun forEnvironments(
        context: Context,
        includeInactive: Boolean,
        action: (LinuxExecutionBackend, File) -> String?,
    ): Result = collectResults(LinuxDistribution.entries.flatMap { distribution ->
        val selected = LinuxEnvironmentPaths.rootfsDir(context, distribution)
        val backends = if (includeInactive) LinuxExecutionBackend.entries else {
            listOf(LinuxEnvironmentPaths.backendOf(selected.absolutePath))
        }
        backends.map { backend ->
            val name = "${distribution.wireName} (${backend.wireName})"
            name to {
                val rootfs = if (includeInactive) LinuxEnvironmentPaths.rootfsDir(context, distribution, backend) else selected
                if (!LinuxEnvironmentPaths.rootfsReady(rootfs.absolutePath)) Outcome.NotReady
                else action(backend, rootfs)?.let { Outcome.Failed(it) } ?: Outcome.Done
            }
        }
    })

    internal sealed interface Outcome {
        data object NotReady : Outcome
        data object Done : Outcome
        data class Failed(val description: String) : Outcome
    }

    internal fun collectResults(operations: List<Pair<String, () -> Outcome>>): Result {
        val synced = mutableListOf<String>()
        val skipped = mutableListOf<String>()
        val errors = mutableListOf<String>()
        operations.forEach { (name, operation) ->
            val outcome = try {
                operation()
            } catch (_: IOException) {
                Outcome.Failed("无法安全访问凭据；旧版文件或目录可能需要手动处理")
            } catch (_: SecurityException) {
                Outcome.Failed("没有访问凭据文件的权限")
            } catch (_: IllegalArgumentException) {
                Outcome.Failed("环境路径无效")
            }
            when (outcome) {
                Outcome.Done -> synced += name
                Outcome.NotReady -> skipped += name
                is Outcome.Failed -> errors += "$name：${outcome.description}"
            }
        }
        return Result(synced, skipped, errors.joinToString("；").ifEmpty { null })
    }

    private fun executeChroot(script: String): String? {
        val result = try {
            executor.execute(script, timeoutMillis = 20_000)
        } catch (_: Exception) {
            return "Root 命令未完成"
        }
        if (result.ok) return null
        return when (result.errorCode) {
            "ROOT_REQUIRED" -> "需要 Root 权限"
            "ROOT_UNAVAILABLE" -> "拿不到 Root（su 不可用）"
            else -> "Root 命令失败（${result.errorCode}）"
        }
    }

    private fun chrootSyncScript(rootfs: File, login: String, credentials: String, hosts: String): String {
        val home = File(rootfs, "root").absolutePath
        val config = quote("$home/.gitconfig")
        val credentialsFile = quote("$home/.git-credentials")
        val ghDir = quote("$home/.config/gh")
        val ghHosts = quote("$home/.config/gh/hosts.yml")
        return buildString {
            append("set -e\numask 077\n")
            append("mkdir -p $ghDir\n")
            append("printf %s '${encode(credentials)}' | base64 -d > $credentialsFile\n")
            append("chmod 600 $credentialsFile\n")
            append("[ -f $config ] || : > $config\n")
            append("grep -q 'credential \"https://github.com\"' $config 2>/dev/null || ")
            append("printf '\\n[credential \"https://github.com\"]\\n\\thelper = store\\n' >> $config\n")
            append("grep -q '^[[:space:]]*email' $config 2>/dev/null || ")
            append("printf '\\n[user]\\n\\tname = $login\\n\\temail = $login@users.noreply.github.com\\n' >> $config\n")
            append("chmod 600 $config\n")
            append("if [ -x ${quote("$rootfs/usr/bin/gh")} ] || [ -x ${quote("$rootfs/usr/local/bin/gh")} ]; then\n")
            append("printf %s '${encode(hosts)}' | base64 -d > $ghHosts\n")
            append("chmod 600 $ghHosts\nfi\n")
        }
    }

    private fun quote(text: String): String = "'${text.replace("'", "'\\''")}'"
    private fun encode(text: String): String = Base64.getEncoder().encodeToString(text.toByteArray(Charsets.UTF_8))
}
