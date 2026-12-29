package app.nativeguide.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.nativeguide.privacy.ConsentLabels
import app.nativeguide.privacy.PrivacyNotice

/** P-AN: what the privacy screen says when consent is withdrawn. English, like the rest of the home screen. */
internal const val WITHDRAW_LABEL = "Withdraw consent"
internal const val WITHDRAW_NOTE =
    "This removes your saved key, your app list and your agreement from this phone. To stop NativeGuide " +
        "completely, also turn it off in Accessibility settings."
internal const val WITHDRAWN_NOTE =
    "Consent withdrawn. Your key and your app list were removed from this phone. To stop NativeGuide " +
        "completely, turn it off in Accessibility settings."
internal const val OPEN_ACCESSIBILITY = "Open Accessibility settings"
internal const val PRIVACY_ROW = "How NativeGuide handles your data, and your rights."
internal const val READ_NOTICE = "Read the privacy notice"

/**
 * P-AN: the first screen until the person agrees: a short summary in their language, the full notice,
 * and an explicit "I agree" (nothing is pre-ticked). Nothing else on the home screen is usable before.
 */
@Composable
internal fun ConsentScreen(
    labels: ConsentLabels,
    withdrawn: Boolean,
    onAgree: () -> Unit,
    onReadFull: () -> Unit,
    onOpenAccessibility: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Surface(modifier = Modifier.fillMaxSize(), color = colors.background) {
        Column(
            modifier = Modifier
                .safeDrawingPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            BrandHeader()
            if (withdrawn) {
                PrivacyCard {
                    Text(WITHDRAWN_NOTE, style = MaterialTheme.typography.bodyLarge)
                    OutlinedButton(onClick = onOpenAccessibility) { Text(OPEN_ACCESSIBILITY) }
                }
            }
            Text(
                text = labels.title,
                style = MaterialTheme.typography.headlineSmall,
                modifier = Modifier.semantics { heading() },
            )
            PrivacyCard {
                for (bullet in labels.bullets) {
                    Text("\u2022 $bullet", style = MaterialTheme.typography.bodyLarge)
                }
            }
            OutlinedButton(onClick = onReadFull, modifier = Modifier.fillMaxWidth()) { Text(labels.readFull) }
            Text(labels.fullInEnglish, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
            Button(onClick = onAgree, modifier = Modifier.fillMaxWidth()) { Text(labels.agree) }
        }
    }
}

/** P-AN: the full privacy notice, reachable from the consent step and from the home screen at any time. */
@Composable
internal fun PrivacyNoticeScreen(consentGiven: Boolean, onBack: () -> Unit, onWithdraw: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(modifier = Modifier.fillMaxSize(), color = colors.background) {
        Column(
            modifier = Modifier
                .safeDrawingPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            OutlinedButton(onClick = onBack) { Text("Back") }
            Text(
                text = "Privacy notice",
                style = MaterialTheme.typography.headlineSmall,
                modifier = Modifier.semantics { heading() },
            )
            for ((heading, lines) in PrivacyNotice.sections) {
                PrivacyCard {
                    Text(
                        text = heading,
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.semantics { heading() },
                    )
                    for (line in lines) Text(line, style = MaterialTheme.typography.bodyLarge)
                }
            }
            if (consentGiven) {
                PrivacyCard {
                    Text(WITHDRAW_NOTE, style = MaterialTheme.typography.bodyLarge)
                    OutlinedButton(onClick = onWithdraw) { Text(WITHDRAW_LABEL) }
                }
            }
        }
    }
}

/** P-AN: the home screen's Privacy row. */
@Composable
internal fun PrivacySection(onOpen: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(
            text = "PRIVACY",
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.semantics { heading() },
        )
        PrivacyCard {
            Text(PRIVACY_ROW, style = MaterialTheme.typography.bodyLarge)
            OutlinedButton(onClick = onOpen) { Text(READ_NOTICE) }
        }
    }
}

@Composable
private fun PrivacyCard(content: @Composable () -> Unit) {
    OutlinedCard(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.outlinedCardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLowest),
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) { content() }
    }
}
