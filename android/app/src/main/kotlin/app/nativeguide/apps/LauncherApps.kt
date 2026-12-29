package app.nativeguide.apps

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import app.nativeguide.screen.ScreenReader

/**
 * v2-C: reads the names of the apps a person can open from the home screen, through the launcher intent
 * that the manifest's `<queries>` declares (no QUERY_ALL_PACKAGES, no other permission). Called only
 * after the person agreed to the privacy notice and tapped "Let NativeGuide know my apps" or "Refresh".
 * The banking and UPI deny list is the guide's own file. Slow on a full phone: never on the main thread.
 * Nothing here logs.
 */
object LauncherApps {
    /** The cleaned names ([AppList.build]), or null when Android or the deny list could not be read. */
    fun read(context: Context): List<String>? = try {
        val denyList = ScreenReader.loadDenyList(context)
        val manager = context.packageManager
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val found = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            manager.queryIntentActivities(launcher, PackageManager.ResolveInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            manager.queryIntentActivities(launcher, 0)
        }
        val entries = found.map { info ->
            val label = try {
                info.loadLabel(manager)
            } catch (_: RuntimeException) {
                null // an app that went away meanwhile: no name, so it is left out
            }
            LauncherEntry(info.activityInfo?.packageName, label)
        }
        AppList.build(entries, context.packageName, denyList)
    } catch (_: Exception) {
        // A missing deny list or a PackageManager failure: nothing is read rather than read unfiltered.
        null
    }
}
