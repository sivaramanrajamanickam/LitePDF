package app.litepdf.ui

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.widget.Toast
import app.litepdf.compress.OutputStore

/** Hand-offs to other apps. LitePDF has no internet access, so lookups use apps already on the phone. */
object Intents {
    fun copy(context: Context, text: String) {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("LitePDF", text))
        if (Build.VERSION.SDK_INT < 33) toast(context, "Copied")
    }

    /** Dictionary lookup: offers every installed app that handles "process text" (dictionaries, Translate, etc.). */
    fun define(context: Context, text: String) {
        val intent = Intent(Intent.ACTION_PROCESS_TEXT).setType("text/plain")
            .putExtra(Intent.EXTRA_PROCESS_TEXT, text.trim())
            .putExtra(Intent.EXTRA_PROCESS_TEXT_READONLY, true)
        val handlers = context.packageManager.queryIntentActivities(intent, 0)
        if (handlers.isEmpty()) {
            toast(context, "No dictionary app found. Install an offline dictionary (for example from F-Droid or Play Store) and try again.")
            return
        }
        start(context, Intent.createChooser(intent, "Look up \"${text.trim().take(30)}\""))
    }

    fun translate(context: Context, text: String) {
        val t = text.trim()
        // Android 10+: system translate action (Google Translate and others; offline packs work offline).
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val i = Intent(Intent.ACTION_TRANSLATE).putExtra(Intent.EXTRA_TEXT, t)
            if (i.resolveActivity(context.packageManager) != null) { start(context, i); return }
        }
        val gt = Intent(Intent.ACTION_PROCESS_TEXT).setType("text/plain")
            .putExtra(Intent.EXTRA_PROCESS_TEXT, t).putExtra(Intent.EXTRA_PROCESS_TEXT_READONLY, true)
            .setPackage("com.google.android.apps.translate")
        if (gt.resolveActivity(context.packageManager) != null) { start(context, gt); return }
        define(context, t)
    }

    fun sharePdf(context: Context, uri: Uri, title: String = "Share PDF") {
        val u = OutputStore.shareableUri(context, uri)
        val i = Intent(Intent.ACTION_SEND).setType("application/pdf").putExtra(Intent.EXTRA_STREAM, u)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        start(context, Intent.createChooser(i, title))
    }

    fun shareText(context: Context, text: String) {
        start(context, Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), "Share"))
    }

    fun start(context: Context, intent: Intent) {
        try {
            context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: ActivityNotFoundException) {
            toast(context, "No app on this phone can do that.")
        } catch (e: SecurityException) {
            toast(context, "That app refused the request.")
        }
    }

    fun toast(context: Context, msg: String) = Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
}
