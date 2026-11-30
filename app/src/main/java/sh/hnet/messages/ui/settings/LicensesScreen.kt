@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package sh.hnet.messages.ui.settings

import androidx.annotation.RawRes
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import sh.hnet.messages.R
import sh.hnet.messages.ui.components.DialogConfirmButton
import sh.hnet.messages.ui.components.SettingsGroup
import sh.hnet.messages.ui.components.SettingsPage
import sh.hnet.messages.ui.components.settingsRowColors

/** A license a shipped component comes under: its name and its text. */
private enum class License(@param:StringRes val label: Int, @param:RawRes val text: Int) {
    APACHE(R.string.label_apache_license, R.raw.apache_license_2_0),
    BSD(R.string.label_bsd_license, R.raw.bsd_3_clause_protobuf),
}

/**
 * What ships in the app and under which license (checked against the release runtime classpath and
 * its POMs; update when a dependency is added): all Apache 2.0 but the Protocol Buffers runtime DataStore
 * carries (`datastore-preferences-external-protobuf`, BSD 3-Clause).
 */
private val COMPONENTS = listOf(
    "AndroidX (Jetpack Compose, Material 3, Navigation 3, Room, DataStore, Media3, Lifecycle, Activity, Core)" to License.APACHE,
    "Protocol Buffers (in DataStore)" to License.BSD,
    "Kotlin" to License.APACHE,
    "kotlinx.coroutines" to License.APACHE,
    "kotlinx.serialization" to License.APACHE,
    "Guava" to License.APACHE,
    "Okio" to License.APACHE,
    "JSpecify" to License.APACHE,
    "JetBrains Java Annotations" to License.APACHE,
    "libphonenumber (with its geocoder)" to License.APACHE,
    "AOSP Messaging's MMS PDU codec, ported to Kotlin (The Android Open Source Project, Esmertec AG)" to License.APACHE,
    "Material Symbols" to License.APACHE,
)

/**
 * Settings › About › Licenses: each component and its license, the text on tap.
 */
@Composable
fun LicensesScreen(onBack: () -> Unit) {
    val resources = LocalResources.current
    var showing by rememberSaveable { mutableStateOf<License?>(null) }
    SettingsPage(title = stringResource(R.string.label_licenses), onBack = onBack) {
        SettingsGroup {
            COMPONENTS.forEach { (name, license) ->
                row { shapes ->
                    SegmentedListItem(
                        onClick = { showing = license },
                        shapes = shapes,
                        colors = settingsRowColors(),
                        supportingContent = { Text(stringResource(license.label)) },
                    ) {
                        Text(name)
                    }
                }
            }
        }
    }
    showing?.let { license ->
        val text = remember(resources, license) { resources.openRawResource(license.text).bufferedReader().use { it.readText() } }
        AlertDialog(
            onDismissRequest = { showing = null },
            title = { Text(stringResource(license.label)) },
            text = {
                SelectionContainer(Modifier.heightIn(max = 480.dp).verticalScroll(rememberScrollState())) {
                    Text(text, style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = { DialogConfirmButton(onClick = { showing = null }) { Text(stringResource(R.string.button_close)) } },
        )
    }
}
