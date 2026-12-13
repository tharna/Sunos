package fi.arcticloon.sunosonos.capture

import android.content.Context
import android.content.Intent
import android.net.Uri

/** Finds the installed Suno app, so capture can record only its sound. */
object SunoApp {
    /** The Suno app's package on Google Play. Declared in the manifest's <queries> so it's visible. */
    const val PACKAGE = "com.suno.android"

    data class Info(val packageName: String, val label: String, val uid: Int)

    fun find(context: Context): Info? {
        val pm = context.packageManager
        val candidates = buildList {
            add(PACKAGE)
            // Fallback: whatever handles suno.com links and has "suno" in its package name.
            val view = Intent(Intent.ACTION_VIEW, Uri.parse("https://suno.com/song/00000000-0000-0000-0000-000000000000"))
                .addCategory(Intent.CATEGORY_BROWSABLE)
            runCatching { pm.queryIntentActivities(view, 0) }.getOrDefault(emptyList())
                .map { it.activityInfo.packageName }
                .filter { it != context.packageName && it.contains("suno", ignoreCase = true) }
                .forEach(::add)
        }
        for (pkg in candidates.distinct()) {
            val info = runCatching {
                val ai = pm.getApplicationInfo(pkg, 0)
                Info(pkg, pm.getApplicationLabel(ai).toString(), ai.uid)
            }.getOrNull()
            if (info != null) return info
        }
        return null
    }
}
