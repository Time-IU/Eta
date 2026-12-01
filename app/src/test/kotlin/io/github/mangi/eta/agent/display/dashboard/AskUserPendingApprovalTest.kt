package io.github.mangi.eta.agent.display.dashboard

import android.app.Application
import android.content.Context
import io.github.mangi.eta.testsupport.EtaRobolectricTestRunner
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(EtaRobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class AskUserPendingApprovalTest : AskUserPendingApprovalContract() {
    override val context: Context get() = RuntimeEnvironment.getApplication()
}
