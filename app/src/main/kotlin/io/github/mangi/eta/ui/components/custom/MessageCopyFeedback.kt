package io.github.mangi.eta.ui.components.custom

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import io.github.mangi.eta.R
import io.github.mangi.eta.ui.components.coui.messageDialogInk
import io.github.mangi.eta.ui.components.coui.messageDialogShape
import io.github.mangi.eta.ui.components.coui.messageDialogSurface
import kotlinx.coroutines.delay
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** Only explicit app actions opt in. Do not intercept native clipboard writes or add a second popup. */
internal class MessageCopyFeedback {
    var token by mutableStateOf<Any?>(null)
        private set

    fun copy(text: String, write: (AnnotatedString) -> Unit) {
        write(AnnotatedString(text))
        token = Any()
    }

    fun expire(token: Any) {
        if (this.token === token) this.token = null
    }
}

@Composable
internal fun MessageCopiedLabel(feedback: MessageCopyFeedback, modifier: Modifier = Modifier) {
    val token = feedback.token ?: return
    LaunchedEffect(feedback, token) {
        delay(1_500)
        feedback.expire(token)
    }
    Text(
        text = stringResource(R.string.copy_copied),
        modifier = modifier.padding(top = 4.dp)
            .background(messageDialogSurface(), messageDialogShape())
            .padding(horizontal = 10.dp, vertical = 4.dp)
            .semantics { liveRegion = LiveRegionMode.Polite },
        color = messageDialogInk(),
        style = MiuixTheme.textStyles.footnote1,
    )
}
