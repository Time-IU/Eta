#!/usr/bin/env python3
"""Source wiring and localization checks; not an Android runtime test."""
import unittest
import xml.etree.ElementTree as ET
from pathlib import Path

MAIN = Path(__file__).resolve().parents[2] / 'app/src/main'
KOTLIN = MAIN / 'kotlin/io/github/mangi/eta'
VOICE = KOTLIN / 'agent/voice'
SERVICE = (VOICE / 'EtaWakeService.kt').read_text(encoding='utf-8')
UI = (KOTLIN / 'ui/screens/voice/WakeWordSection.kt').read_text(encoding='utf-8')


class WakeNotificationContract(unittest.TestCase):
    def test_only_microphone_is_requested_and_denial_does_not_select(self):
        self.assertNotIn('POST_NOTIFICATIONS', UI)
        self.assertIn('ActivityResultContracts.RequestPermission()', UI)
        self.assertIn('if (granted && pending != WakeMode.OFF) applyMode(pending)', UI)
        self.assertIn('request.launch(Manifest.permission.RECORD_AUDIO)', UI)
        self.assertIn('if (mode == WakeMode.OFF) applyMode(mode)', UI)
        self.assertIn('else if (!recognitionEnabled)', UI)
        policy = (VOICE / 'WakeEntryPolicy.kt').read_text(encoding='utf-8')
        self.assertIn('checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED', policy)
        self.assertIn('mode != WakeMode.ALWAYS || SystemAssistantRoleGateway.isRoleHeld(this)', policy)

    def test_notification_visibility_only_guards_preexisting_sessions(self):
        authorization = SERVICE.split('private fun authorized(', 1)[1].split('private fun ', 1)[0]
        self.assertIn('context.wakePlatformAuthorized(mode) && Settings.canDrawOverlays(context)', authorization)
        self.assertNotRegex(authorization, 'Notification|POST_NOTIFICATIONS')
        restore = SERVICE.split('private fun restore(', 1)[1].split('internal fun resumeVisible', 1)[0]
        self.assertIn('saved.getBoolean(NOTIFICATION_OPTIONAL, false)', restore)
        self.assertIn('sessionAuthorized(context, session)', restore)
        self.assertIn('recoverWakeMode(', restore)
        runtime = SERVICE.split('private fun sessionAuthorized(', 1)[1].split('private fun ', 1)[0]
        self.assertIn('session.notificationOptional || legacyNotificationVisible(context)', runtime)
        self.assertIn('awaitWakeCaptureRevocation { sessionAuthorized(this@EtaWakeService, session) }', SERVICE)
        self.assertIn('beforeRecording = { sessionAuthorized(this@EtaWakeService, session) }', SERVICE)
        self.assertIn('REASON_PERMISSION_CHANGE', restore)
        self.assertEqual(SERVICE.count('legacyNotificationVisible('), 2)
        self.assertEqual(SERVICE.count('.putBoolean(NOTIFICATION_OPTIONAL, true)'), 1)
        selection = SERVICE.split('internal fun select(', 1)[1].split('internal fun recoverWakeMode', 1)[0]
        self.assertLess(selection.index('if (!authorized(context, mode))'), selection.index('.putBoolean(NOTIFICATION_OPTIONAL, true)'))

    def test_microphone_foreground_notification_and_failure_handling_are_kept(self):
        notification = (VOICE / 'WakeNotification.kt').read_text(encoding='utf-8')
        self.assertIn('CHANNEL = "eta_wake_word"', SERVICE)
        self.assertIn('createNotificationChannel(NotificationChannel(CHANNEL', SERVICE)
        self.assertIn('WakeNotification.start(this, CHANNEL, next, open, stop)', SERVICE)
        self.assertIn('service.startForeground(ID, card.build(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)', notification)
        self.assertIn('Notification.Builder(service, channel)', notification)
        self.assertIn('addAction(', notification)
        start = SERVICE.split('private fun start(', 1)[1].split('internal fun select(', 1)[0]
        self.assertIn('forget(context)', start)
        self.assertIn('R.string.wake_failed', start)
        self.assertEqual(start.count('context.startForegroundService('), 1)

    def test_async_failure_only_clears_its_own_session(self):
        self.assertIn('catch (_: Exception) { ensureActive(); fail(session) }', SERVICE)
        self.assertIn('catch (_: LinkageError) { ensureActive(); fail(session) }', SERVICE)
        failure = SERVICE.split('private fun fail(', 1)[1].split('override fun onDestroy', 1)[0]
        self.assertLess(failure.index('if (!ownsSession(this, session)) return'), failure.index('forget(this)'))
        self.assertLess(failure.index('forget(this)'), failure.index('stopSelf(latestStartId)'))
        self.assertIn('.putString(SESSION_GENERATION, UUID.randomUUID().toString())', SERVICE)
        foreground = SERVICE.split('WakeNotification.start(', 1)[1].split('job = scope.launch', 1)[0]
        self.assertIn('fail(session)', foreground)
        self.assertIn('return START_NOT_STICKY', foreground)

    def test_stop_pending_intent_identity_is_bound_before_any_cleanup(self):
        self.assertIn('.setData(Uri.fromParts("eta-wake-stop", session.generation, null))', SERVICE)
        command = SERVICE.split('override fun onStartCommand(', 1)[1].split('val session = restore(this)', 1)[0]
        self.assertLess(command.index('commandGeneration != currentGeneration(this)'), command.index('disable()'))
        self.assertIn('return START_STICKY', command)
        self.assertIn('intent.data?.schemeSpecificPart ?: LEGACY_GENERATION', command)

    def test_stop_entry_and_permission_copy_in_three_locales(self):
        for locale, notification_off, settings, microphone in (
            ('values', 'notifications are off', 'Voice settings', 'microphone'),
            ('values-b+zh+Hans', '通知关闭', '语音设置', '麦克风'),
            ('values-b+zh+Hant', '通知關閉', '語音設定', '麥克風'),
        ):
            with self.subTest(locale=locale):
                strings = {item.attrib['name']: item.text for item in ET.parse(MAIN / 'res' / locale / 'wake_word.xml').getroot()}
                self.assertIn(notification_off, strings['wake_note'])
                self.assertIn(settings, strings['wake_note'])
                self.assertIn(microphone, strings['wake_permission'])
                self.assertNotRegex(strings['wake_permission'] + strings['wake_failed'], 'notifications|通知')


if __name__ == '__main__':
    unittest.main()
