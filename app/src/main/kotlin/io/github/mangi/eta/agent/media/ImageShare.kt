package io.github.mangi.eta.agent.media

import android.content.ClipData
import android.content.Intent
import android.net.Uri

/** Only a temporary read grant for the selected receiver, including on OEM chooser implementations. */
internal fun imageShareChooser(uri: Uri, mime: String, title: String): Intent {
    require(uri.scheme == "content" && !uri.authority.isNullOrEmpty() && mime.startsWith("image/"))
    val clip = ClipData.newRawUri("image", uri)
    val send = Intent(Intent.ACTION_SEND).apply {
        type = if (mime == "image/jpg") "image/jpeg" else mime
        clipData = clip
        putExtra(Intent.EXTRA_STREAM, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    return Intent.createChooser(send, title).apply {
        clipData = clip
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}
