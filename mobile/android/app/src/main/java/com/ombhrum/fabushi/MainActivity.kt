package com.ombhrum.fabushi

import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import com.ombhrum.fabushi.core.KernelClient
import com.ombhrum.fabushi.core.MahayanaHost
import com.ombhrum.fabushi.phonecontrol.AndroidPhoneControlDriver
import com.ombhrum.fabushi.phonecontrol.PhoneControlBridge
import com.ombhrum.fabushi.ui.shell.FabushiAppShell
import com.ombhrum.fabushi.viewmodel.AppViewModel
import com.ombhrum.fabushi.viewmodel.ChatsViewModel
import com.ombhrum.fabushi.viewmodel.PluginsViewModel
import com.ombhrum.fabushi.viewmodel.SettingsViewModel
import com.ombhrum.fabushi.viewmodel.SwipeViewModel
import com.ombhrum.fabushi.viewmodel.TasksViewModel

/**
 * Single root Activity for Fabushi Android v3.1.0 (Desktop v2.60.2 parity).
 * Wires the unified Rust [MahayanaHost] + [KernelClient], headless [AndroidPhoneControlDriver]
 * + [PhoneControlBridge], deep-link routing (`fabushi://`, `fabushi-app://`), modular ViewModels,
 * and the guest-first 4-tab [FabushiAppShell].
 */
class MainActivity : ComponentActivity() {
    private lateinit var host: MahayanaHost
    private lateinit var kernelClient: KernelClient
    private lateinit var phoneControlBridge: PhoneControlBridge

    private lateinit var appViewModel: AppViewModel
    private lateinit var chatsViewModel: ChatsViewModel
    private lateinit var swipeViewModel: SwipeViewModel
    private lateinit var pluginsViewModel: PluginsViewModel
    private lateinit var tasksViewModel: TasksViewModel
    private lateinit var settingsViewModel: SettingsViewModel
    private lateinit var updateViewModel: AndroidUpdateViewModel

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        host = MahayanaHost(applicationContext)
        kernelClient = KernelClient(host)
        val phoneDriver = AndroidPhoneControlDriver(applicationContext)
        phoneControlBridge = PhoneControlBridge(
            client = kernelClient,
            driver = phoneDriver,
            scope = lifecycleScope,
        )

        val factory = FabushiViewModelFactory(
            client = kernelClient,
            phoneControl = phoneControlBridge,
        )
        appViewModel = ViewModelProvider(this, factory)[AppViewModel::class.java]
        chatsViewModel = ViewModelProvider(this, factory)[ChatsViewModel::class.java]
        swipeViewModel = ViewModelProvider(this, factory)[SwipeViewModel::class.java]
        pluginsViewModel = ViewModelProvider(this, factory)[PluginsViewModel::class.java]
        tasksViewModel = ViewModelProvider(this, factory)[TasksViewModel::class.java]
        settingsViewModel = ViewModelProvider(this, factory)[SettingsViewModel::class.java]
        updateViewModel = ViewModelProvider(this)[AndroidUpdateViewModel::class.java]

        val dm = resources.displayMetrics
        appViewModel.configureDeviceMetadata(
            displayName = "${Build.MANUFACTURER} ${Build.MODEL}".trim().ifBlank { "Android Phone" },
            osName = "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
            resolution = "${dm.widthPixels}x${dm.heightPixels}",
        )
        appViewModel.bootstrap()
        intent?.dataString?.let { appViewModel.handleDeepLink(it) }

        setContent {
            FabushiAppShell(
                kernelClient = kernelClient,
                appViewModel = appViewModel,
                chatsViewModel = chatsViewModel,
                swipeViewModel = swipeViewModel,
                pluginsViewModel = pluginsViewModel,
                tasksViewModel = tasksViewModel,
                settingsViewModel = settingsViewModel,
                updateViewModel = updateViewModel,
            )
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        intent.dataString?.let { appViewModel.handleDeepLink(it) }
    }

    override fun onStart() {
        super.onStart()
        appViewModel.onAppForeground()
        updateViewModel.setForeground(true)
    }

    override fun onStop() {
        updateViewModel.setForeground(false)
        appViewModel.onAppBackground()
        super.onStop()
    }

    override fun onDestroy() {
        phoneControlBridge.stop()
        kernelClient.stopEventPump()
        host.close()
        super.onDestroy()
    }
}

private class FabushiViewModelFactory(
    private val client: KernelClient,
    private val phoneControl: PhoneControlBridge,
) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T = when {
        modelClass.isAssignableFrom(AppViewModel::class.java) -> AppViewModel(client, phoneControl) as T
        modelClass.isAssignableFrom(ChatsViewModel::class.java) -> ChatsViewModel(client) as T
        modelClass.isAssignableFrom(SwipeViewModel::class.java) -> SwipeViewModel(client) as T
        modelClass.isAssignableFrom(PluginsViewModel::class.java) -> PluginsViewModel(client) as T
        modelClass.isAssignableFrom(TasksViewModel::class.java) -> TasksViewModel(client) as T
        modelClass.isAssignableFrom(SettingsViewModel::class.java) -> SettingsViewModel(client, phoneControl) as T
        else -> error("Unknown ViewModel class: ${modelClass.name}")
    }
}
