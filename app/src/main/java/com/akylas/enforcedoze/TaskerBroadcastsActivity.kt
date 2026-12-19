package com.akylas.enforcedoze

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.akylas.enforcedoze.ui.theme.EnforceDozeTheme
import kotlinx.coroutines.launch

class TaskerBroadcastsActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)

        val items = listOf(
            TaskerBroadcastsItem(
                "com.akylas.enforcedoze.ENABLE_FORCEDOZE",
                "Broadcast values required: None"
            ),
            TaskerBroadcastsItem(
                "com.akylas.enforcedoze.DISABLE_FORCEDOZE",
                "Broadcast values required: None"
            ),
            TaskerBroadcastsItem(
                "com.akylas.enforcedoze.ADD_WHITELIST",
                "Broadcast values required:\npackageName\n\npackageName must be a valid full package name of the app you want to add to the whitelist."
            ),
            TaskerBroadcastsItem(
                "com.akylas.enforcedoze.REMOVE_WHITELIST",
                "Broadcast values required:\npackageName\n\npackageName must be a valid full package name of the app you want to remove from the whitelist."
            ),
            TaskerBroadcastsItem(
                "com.akylas.enforcedoze.CHANGE_SETTING",
                "Broadcast values required:\nsettingName\nsettingValue\n\nsettingName can be one of:\n" +
                    "1) ignoreIfHotspot\n" +
                    "2) turnOffDataInDoze\n" +
                    "3) turnOffWiFiInDoze\n" +
                    "4) ignoreLockscreenTimeout\n" +
                    "5) dozeEnterDelay\n" +
                    "6) autoRotateAndBrightnessFix (legacy alias: useAutoRotateAndBrightnessFix)\n" +
                    "7) disableMotionSensors (legacy alias: enableSensors)\n" +
                    "8) disableWhenCharging\n" +
                    "9) showPersistentNotif\n" +
                    "10) useNonRootSensorWorkaround\n\n" +
                    "settingValue can be:\n1) true\n2) false\n3) an integer value (ONLY for dozeEnterDelay)"
            )
        )

        setContent {
            EnforceDozeTheme {
                TaskerBroadcastsScreen(
                    items = items,
                    onBack = { onBackPressedDispatcher.onBackPressed() },
                    onCopyBroadcast = { action -> copyToClipboard(action) }
                )
            }
        }
    }

    private fun copyToClipboard(action: String) {
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        clipboard?.setPrimaryClip(ClipData.newPlainText("fd_broadcast", action))
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TaskerBroadcastsScreen(
    items: List<TaskerBroadcastsItem>,
    onBack: () -> Unit,
    onCopyBroadcast: (String) -> Unit
) {
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val copiedMessage = stringResource(R.string.copied_broadcast_toast)

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(text = stringResource(R.string.tasker_broadcast_setting_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            painter = painterResource(R.drawable.ic_arrow_back_24dp),
                            contentDescription = stringResource(R.string.back_content_description)
                        )
                    }
                }
            )
        },
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) }
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            items(items = items, key = { it.broadcastName() }) { item ->
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            onCopyBroadcast(item.broadcastName())
                            scope.launch {
                                snackbarHostState.showSnackbar(copiedMessage)
                            }
                        },
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceVariant
                    )
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp)
                    ) {
                        Text(
                            text = item.broadcastName(),
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = item.broadcastValues(),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}
