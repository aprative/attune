package app.attune.ui

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import app.attune.capture.CaptureService

class MainActivity : ComponentActivity() {

    private val vm: MainViewModel by viewModels()
    private var startAfterPermission = false

    private val permissionLauncher = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (startAfterPermission && hasMicPermission()) CaptureService.start(this)
        startAfterPermission = false
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            AttuneTheme {
                AttuneRoot(
                    vm = vm,
                    hasMicPermission = ::hasMicPermission,
                    requestPermissions = { requestPermissions(startAfter = false) },
                    startRecording = ::startRecording,
                    batteryExempt = ::isBatteryExempt,
                    requestBatteryExemption = ::requestBatteryExemption,
                )
            }
        }
        if (savedInstanceState == null) {
            if (intent?.action == ACTION_RESUME_RECORDING) {
                handleIntent(intent)
            } else if (!hasMicPermission() || !hasNotificationPermission()) {
                requestPermissions(startAfter = false)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        if (intent?.action == ACTION_RESUME_RECORDING && vm.pairing.value != null) startRecording()
    }

    /** Starting here, while the app is visible, is what Android 14+ requires for a microphone service. */
    private fun startRecording() {
        if (hasMicPermission()) CaptureService.start(this) else requestPermissions(startAfter = true)
    }

    private fun requestPermissions(startAfter: Boolean) {
        startAfterPermission = startAfter
        val perms = buildList {
            add(Manifest.permission.RECORD_AUDIO)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) add(Manifest.permission.POST_NOTIFICATIONS)
        }
        permissionLauncher.launch(perms.toTypedArray())
    }

    private fun hasMicPermission() =
        ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    private fun hasNotificationPermission() =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    private fun isBatteryExempt(): Boolean =
        getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)

    @SuppressLint("BatteryLife") // all-day recording is this app's core purpose
    private fun requestBatteryExemption() {
        startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
    }

    companion object {
        const val ACTION_RESUME_RECORDING = "app.attune.action.RESUME_RECORDING"
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AttuneRoot(
    vm: MainViewModel,
    hasMicPermission: () -> Boolean,
    requestPermissions: () -> Unit,
    startRecording: () -> Unit,
    batteryExempt: () -> Boolean,
    requestBatteryExemption: () -> Unit,
) {
    val pairing by vm.pairing.collectAsState()
    var tab by rememberSaveable { mutableIntStateOf(if (pairing == null) 2 else 0) }
    val tabs = listOf("Status", "Enroll", "Pairing")

    Scaffold { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            PrimaryTabRow(selectedTabIndex = tab) {
                tabs.forEachIndexed { i, title ->
                    Tab(selected = tab == i, onClick = { tab = i }, text = { Text(title) })
                }
            }
            when (tab) {
                0 -> StatusScreen(vm, hasMicPermission, requestPermissions, startRecording, batteryExempt, requestBatteryExemption)
                1 -> EnrollmentScreen(vm, hasMicPermission, requestPermissions)
                else -> PairingScreen(vm, onPaired = { tab = 0 })
            }
        }
    }
}

@Composable
private fun AttuneTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val context = LocalContext.current
    val scheme = when {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        dark -> darkColorScheme()
        else -> lightColorScheme()
    }
    MaterialTheme(colorScheme = scheme) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { content() }
    }
}
