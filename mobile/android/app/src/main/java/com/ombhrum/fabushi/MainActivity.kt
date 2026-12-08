package com.ombhrum.fabushi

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
import com.ombhrum.fabushi.viewmodel.SettingsViewModel
import com.ombhrum.fabushi.viewmodel.TasksViewModel

/**
 * Single root Activity for Fabushi Android v3.0.0.
 * Wires the unified Rust [MahayanaHost] + [KernelClient], headless [AndroidPhoneControlDriver]
 * + [PhoneControlBridge], modular ViewModels, and the 3-tab [FabushiAppShell].
 */
class MainActivity : ComponentActivity() {
    private lateinit var host: MahayanaHost
    private lateinit var kernelClient: KernelClient
    private lateinit var phoneControlBridge: PhoneControlBridge

    private lateinit var appViewModel: AppViewModel
    private lateinit var chatsViewModel: ChatsViewModel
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

        setContent {
            FabushiAppShell(
                appViewModel = appViewModel,
                chatsViewModel = chatsViewModel,
                tasksViewModel = tasksViewModel,
                settingsViewModel = settingsViewModel,
                updateViewModel = updateViewModel,
            )
        }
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
        modelClass.isAssignableFrom(TasksViewModel::class.java) -> TasksViewModel(client) as T
        modelClass.isAssignableFrom(SettingsViewModel::class.java) -> SettingsViewModel(client, phoneControl) as T
        else -> error("Unknown ViewModel class: ${modelClass.name}")
    }
}
