package app.nativeguide.apps

import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build

/**
 * 30 Dec: the names a person sees for one app: its application label and the labels of its launcher
 * entries (a home screen icon may read "Chrome" while the app's own label is longer). The guide uses
 * them only to tell that the app a tapped icon names has opened. Apps without a launcher entry are not
 * visible under the manifest's `<queries>` and give no names. Memory only: nothing here logs or sends.
 */
object AppNames {
    fun of(manager: PackageManager, packageName: String): List<String> = try {
        val app = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            manager.getApplicationInfo(packageName, PackageManager.ApplicationInfoFlags.of(0))
        } else {
            manager.getApplicationInfo(packageName, 0)
        }
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(packageName)
        val entries = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            manager.queryIntentActivities(launcher, PackageManager.ResolveInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            manager.queryIntentActivities(launcher, 0)
        }
        (listOf(manager.getApplicationLabel(app)) + entries.map { it.loadLabel(manager) })
            .map { it.toString() }
            .filter { it.isNotBlank() }
            .distinct()
    } catch (_: Exception) {
        // Not visible, gone meanwhile, or a PackageManager failure: no names, so the step is judged as before.
        emptyList()
    }
}
