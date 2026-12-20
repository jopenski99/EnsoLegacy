package com.ensolegacy.mobile.ui.components

import android.content.Context
import android.content.Intent

/**
 * Hand [text] to the system share sheet as plain text (ACTION_SEND). No file,
 * no FileProvider, no permissions — the receiving app gets the text itself.
 */
fun shareText(context: Context, subject: String, text: String) {
    val send = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_SUBJECT, subject)
        putExtra(Intent.EXTRA_TEXT, text)
    }
    context.startActivity(Intent.createChooser(send, subject))
}
