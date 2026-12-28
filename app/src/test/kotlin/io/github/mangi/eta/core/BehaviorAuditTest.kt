package io.github.mangi.eta.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BehaviorAuditTest {
    private fun line(day: String, time: String, area: String, id: String = "r") =
        "$day $time [t1] $area runId=$id"

    @Test
    fun checkpointAndNotificationCountsAreNotLifecycleCounts() {
        val report = BehaviorAudit.report(listOf("2026-11-26" to listOf(
            line("11-26", "12:00:00.000", "ckpt.start"),
            line("11-26", "12:00:00.000", "run.progress.start"),
            line("11-26", "12:00:01.000", "run.fail"),
        ).joinToString("\n")))
        assertTrue(report.contains("会话：开始 0、结束 0、失败或取消 1"))
        assertTrue(report.contains("历史无法补算"))
        assertFalse(report.contains("占开始"))
    }

    @Test
    fun normalRunPairsAcrossMidnightAndYearBoundary() {
        val report = BehaviorAudit.report(listOf(
            "2026-12-31" to line("12-31", "23:59:59.000", "run.start"),
            "2027-01-01" to line("01-01", "00:00:01.000", "run.end"),
        ))
        assertTrue(report.contains("会话：开始 1、结束 1、失败或取消 0"))
        assertTrue(report.contains("平均会话时长：2 秒"))
    }

    @Test
    fun failureOrCancellationConsumesItsStartWithoutCountingAsNormalDuration() {
        listOf("run.fail", "run.cancel").forEach { terminal ->
            val report = BehaviorAudit.report(listOf("2026-11-26" to listOf(
                line("11-26", "12:00:00.000", "run.start"),
                line("11-26", "12:00:01.000", terminal),
                line("11-26", "12:00:02.000", "run.end"),
            ).joinToString("\n")))
            assertTrue(report.contains("没有能配上对"))
        }
    }

    @Test
    fun undatedLegacyOrMalformedRunIdCannotInventDuration() {
        val report = BehaviorAudit.report(listOf("legacy" to listOf(
            line("11-26", "12:00:00.000", "run.start"),
            line("11-26", "12:00:02.000", "run.end"),
        ).joinToString("\n")))
        assertTrue(report.contains("没有能配上对"))
        val malformed = BehaviorAudit.report(listOf("2026-11-26" to (
            "11-26 12:00:00.000 [t1] run.start not_runId=r\n" +
                "11-26 12:00:02.000 [t1] run.end not_runId=r"
            )))
        assertTrue(malformed.contains("没有能配上对"))
    }

    @Test
    fun windowTotalsAreNotUsedAsAFailureRateDenominator() {
        val report = BehaviorAudit.report(listOf("2026-11-26" to listOf(
            line("11-26", "12:00:00.000", "run.start", "new"),
            line("11-26", "12:00:01.000", "run.fail", "old-1"),
            line("11-26", "12:00:02.000", "run.fail", "old-2"),
        ).joinToString("\n")))
        assertTrue(report.contains("会话：开始 1、结束 0、失败或取消 2"))
        assertFalse(report.contains("占开始"))
        assertTrue(report.contains("条数差不直接代表失败"))
    }
    @Test
    fun reportExplainsRetentionAndLegacyFailureLimits() {
        val report = BehaviorAudit.report(emptyList())
        assertTrue(report.contains("7 个日志日"))
        assertTrue(report.contains("2 MB"))
        assertTrue(report.contains("读取失败"))
        assertTrue(report.contains("不保证对应唯一终态"))
        assertTrue(report.contains("不是完整执行总账"))
    }

}
