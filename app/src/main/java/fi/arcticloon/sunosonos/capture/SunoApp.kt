package fi.arcticloon.sunosonos.capture

import android.content.Context
import android.content.Intent
import android.net.Uri

/** Finds the installed Suno app, so capture can record only its sound. */
object SunoApp {
    data class Info(val packageName: String, val label: String, val uid: Int)

    fun find(context: Context): Info? {
        val pm = context.packageManager
        val view = Intent(Intent.ACTION_VIEW, Uri.parse("https://suno.com/song/00000000-0000-0000-0000-000000000000"))
            .addCategory(Intent.CATEGORY_BROWSABLE)
        val pkg = pm.queryIntentActivities(view, 0)
            .map { it.activityInfo.packageName }
            .filter { it != context.packageName }
            .firstOrNull { it.contains("suno", ignoreCase = true) }
            ?: return null
        return runCatching {
            val ai = pm.getApplicationInfo(pkg, 0)
            Info(pkg, pm.getApplicationLabel(ai).toString(), ai.uid)
        }.getOrNull()
    }
}
