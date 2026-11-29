package sh.hnet.messages.diag

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { DiagTheme { DiagScreen() } }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun DiagTheme(content: @Composable () -> Unit) {
    val context = LocalContext.current
    MaterialExpressiveTheme(
        colorScheme = if (isSystemInDarkTheme()) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context),
        motionScheme = MotionScheme.standard(),
        content = content,
    )
}

private val PERMISSION_LABELS = mapOf(
    Manifest.permission.READ_PHONE_STATE to R.string.label_section_phone,
    Manifest.permission.READ_PHONE_NUMBERS to R.string.label_section_own_numbers,
    Manifest.permission.READ_SMS to R.string.label_section_messages,
    Manifest.permission.READ_CONTACTS to R.string.label_section_contacts,
)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun DiagScreen(model: DiagViewModel = viewModel()) {
    val context = LocalContext.current
    val state by model.state.collectAsStateWithLifecycle()
    // Bumped after the permission dialog, so the rows read the permissions again
    var asked by remember { mutableIntStateOf(0) }
    val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { asked++ }
    val granted = remember(asked) { MessagingProbe.PERMISSIONS.associateWith { context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED } }

    Scaffold(topBar = { TopAppBar(title = { Text(stringResource(R.string.app_name)) }) }) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item { Text(stringResource(R.string.msg_intro), style = MaterialTheme.typography.bodyMedium) }
            item {
                Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        MessagingProbe.PERMISSIONS.forEach { permission ->
                            val name = stringResource(PERMISSION_LABELS.getValue(permission))
                            Text(stringResource(if (granted[permission] == true) R.string.msg_access_granted else R.string.msg_access_missing, name), style = MaterialTheme.typography.bodyMedium)
                        }
                        Text(stringResource(R.string.msg_sms_restricted), style = MaterialTheme.typography.bodySmall)
                        if (granted.values.any { !it }) {
                            OutlinedButton(onClick = { permissions.launch(MessagingProbe.PERMISSIONS.toTypedArray()) }) { Text(stringResource(R.string.button_allow)) }
                        }
                    }
                }
            }
            item {
                if (state.busy) LoadingIndicator() else Button(onClick = model::read) { Text(stringResource(R.string.button_read)) }
            }
            if (state.summary.isNotEmpty()) item {
                Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
                    Text(state.summary.joinToString("\n"), Modifier.padding(16.dp), fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
                }
            }
            state.reportName?.let { name -> item { Text(stringResource(R.string.msg_report, name), style = MaterialTheme.typography.bodySmall) } }
        }
    }
}
