#!/usr/bin/env python3
"""Source wiring guards; device Binder/PowerManager behaviour requires Android validation."""
from pathlib import Path
import unittest
ROOT = Path(__file__).resolve().parents[2]
BASE = ROOT / 'app/src/main/kotlin/io/github/mangi/eta'
class ExecutionSafetyContract(unittest.TestCase):
    def test_progress_binder_calls_are_dispatched(self):
        text = (BASE / 'agent/runtime/RunProgressNotifier.kt').read_text()
        self.assertNotIn('runCatching { manager(app).notify', text)
        self.assertNotIn('runCatching { manager(app).cancel', text)
        self.assertIn('NotificationWork', text)
    def test_execution_updates_are_dispatched(self):
        text = (BASE / 'agent/runtime/AgentExecutionService.kt').read_text()
        self.assertNotIn('getSystemService(NotificationManager::class.java).notify', text)
        self.assertIn('notificationWork', text)
    def test_task_partial_lock_is_wired(self):
        adapter = BASE / 'agent/runtime/TaskCpuWakeLock.kt'
        self.assertTrue(adapter.is_file(), 'No task-scoped partial CPU lock adapter')
        text = adapter.read_text()
        self.assertIn('PowerManager.PARTIAL_WAKE_LOCK', text)
        self.assertNotIn('ACQUIRE_CAUSES_WAKEUP', text)
        self.assertNotIn('SCREEN_BRIGHT_WAKE_LOCK', text)
        self.assertIn('acquire(timeout', text)
    def test_idle_terminal_does_not_opt_in(self):
        text = (BASE / 'ui/app/TerminalSessionHost.kt').read_text()
        self.assertNotIn('keepCpuAwake = true', text)
    def test_cpu_sources_include_fallback_runs_and_background_jobs(self):
        service = (BASE / 'agent/runtime/AgentExecutionService.kt').read_text()
        self.assertIn('TaskCpuWakeLock.updateRuns(context, activeRunCount)', service)
        adapter = (BASE / 'agent/runtime/TaskCpuWakeLock.kt').read_text()
        self.assertIn('leaseActive || runActive', adapter)
        background = (BASE / 'agent/terminal/TerminalRuntime.kt').read_text()
        self.assertIn('"terminal-background-commands", keepCpuAwake = true', background)
    def test_root_preparation_has_independent_cpu_protection(self):
        text = (BASE / 'ui/app/AgentAppState.kt').read_text()
        start = text.index('if (!RootAccess.isGranted) {', text.index('val preparationJob = scope.launch'))
        end = text.index('preparationJob.start()', start)
        block = text[start:end]
        self.assertIn('TaskCpuWakeLock.setPreparationActive(appContext, runId, true)', block)
        self.assertIn('TaskCpuWakeLock.setPreparationActive(appContext, runId, false)', block)
        self.assertLess(block.index('AgentExecutionService.release(leaseId)'), block.index('TaskCpuWakeLock.setPreparationActive'))

    def test_foreground_promotion_and_stop_entry_remain(self):
        text = (BASE / 'agent/runtime/AgentExecutionService.kt').read_text()
        self.assertIn('startForeground(NOTIFICATION_ID, notification()', text)
        self.assertIn('setAction(ACTION_STOP)', text)
        self.assertIn('stopForeground(STOP_FOREGROUND_REMOVE)', text)
        self.assertIn('notificationWork.cancel(NOTIFICATION_ID)', text)
    def test_related_ordinary_publishers_use_shared_queue(self):
        for name in ['agent/runtime/TaskCompletionNotifier.kt', 'agent/runtime/InterruptedRunNotifier.kt',
                     'agent/accessibility/AccessibilityHealthNotifier.kt',
                     'agent/display/VirtualScreenNotification.kt',
                     'agent/display/dashboard/AgentConfirmGuard.kt',
                     'agent/display/dashboard/AgentLiveActivity.kt',
                     'agent/terminal/BackgroundCommandNotification.kt', 'core/DiagnosticsPatrol.kt']:
            with self.subTest(name=name):
                text = (BASE / name).read_text()
                self.assertIn('QueuedNotifications', text)
                self.assertNotIn('getSystemService(NotificationManager::class.java)', text)
if __name__ == '__main__': unittest.main()
