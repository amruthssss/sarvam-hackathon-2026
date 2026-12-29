package app.nativeguide.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

// v2-C: the home screen's "Your apps" card. English, like the rest of the home screen. The words are
// plain Kotlin, so the JVM tests cover them; the card itself only shows them.

internal object AppsCopy {
    const val TITLE = "YOUR APPS"
    const val INTRO = "NativeGuide can know which apps are on this phone, so it can tell you which app to open."
    val POINTS = listOf(
        "Only the app names are used.",
        "Known banking and payment apps are left out.",
        "The list stays on this phone. It goes with your requests to the NativeGuide server and Sarvam AI, " +
            "only to plan the steps.",
        "You can forget it at any time.",
    )
    const val OPT_IN = "Let NativeGuide know my apps"
    const val REFRESH = "Refresh"
    const val FORGET = "Forget my apps"
    const val FORGOTTEN = "Your app list was removed from this phone."
    const val READ_FAILED = "Could not read your apps. Please try again."
    const val READING = "Reading your apps\u2026"
    const val SHOW_ALL = "Show all"
    const val SHOW_FEWER = "Show fewer"

    /** Every line the card can show, for the tests. */
    fun all(): List<String> =
        listOf(TITLE, INTRO, OPT_IN, REFRESH, FORGET, FORGOTTEN, READ_FAILED, READING, SHOW_ALL, SHOW_FEWER) + POINTS
}

/** How many names the folded card shows before "and N more". */
internal const val APPS_PREVIEW_COUNT = 5

internal fun appsCountLine(count: Int): String = when (count) {
    0 -> "NativeGuide found no apps to remember"
    1 -> "NativeGuide knows 1 app"
    else -> "NativeGuide knows $count apps"
}

/** The names, the first [APPS_PREVIEW_COUNT] and "and N more" unless [expanded]. */
internal fun appsPreview(apps: List<String>, expanded: Boolean): String {
    if (expanded || !canExpand(apps)) return apps.joinToString(", ")
    return apps.take(APPS_PREVIEW_COUNT).joinToString(", ") + " and ${apps.size - APPS_PREVIEW_COUNT} more"
}

internal fun canExpand(apps: List<String>): Boolean = apps.size > APPS_PREVIEW_COUNT

/**
 * Before the opt-in: what knowing the apps means, and the one button that turns it on. After: how many
 * apps NativeGuide knows, a few of their names, Refresh and Forget my apps. The status line is a polite
 * live region, so TalkBack reads the result. Every action is the person's own tap; nothing here reads
 * the phone by itself.
 */
@Composable
internal fun AppsSection(
    optedIn: Boolean,
    apps: List<String>,
    busy: Boolean,
    line: String?,
    expanded: Boolean,
    onToggleExpanded: () -> Unit,
    onRead: () -> Unit,
    onForget: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Section(AppsCopy.TITLE) {
        SectionCard {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (!optedIn) {
                    Text(text = AppsCopy.INTRO, style = MaterialTheme.typography.bodyLarge)
                    for (point in AppsCopy.POINTS) {
                        Text(text = "\u2022 $point", style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
                    }
                    Button(
                        onClick = onRead,
                        enabled = !busy,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 56.dp),
                    ) {
                        Text(AppsCopy.OPT_IN)
                    }
                } else {
                    Text(
                        text = appsCountLine(apps.size),
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.SemiBold,
                    )
                    if (apps.isNotEmpty()) {
                        Text(text = appsPreview(apps, expanded), style = MaterialTheme.typography.bodyMedium)
                    }
                    if (canExpand(apps)) {
                        TextButton(onClick = onToggleExpanded, modifier = Modifier.heightIn(min = 48.dp)) {
                            Text(if (expanded) AppsCopy.SHOW_FEWER else AppsCopy.SHOW_ALL)
                        }
                    }
                    Text(text = AppsCopy.POINTS[2], style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
                    OutlinedButton(
                        onClick = onRead,
                        enabled = !busy,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 56.dp),
                    ) {
                        Text(AppsCopy.REFRESH)
                    }
                    OutlinedButton(
                        onClick = onForget,
                        enabled = !busy,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 56.dp),
                    ) {
                        Text(AppsCopy.FORGET)
                    }
                }

                Column(
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (busy) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 3.dp)
                            Text(text = AppsCopy.READING, style = MaterialTheme.typography.bodyLarge)
                        }
                    } else if (line != null) {
                        Text(text = line, style = MaterialTheme.typography.bodyLarge)
                    }
                }
            }
        }
    }
}
