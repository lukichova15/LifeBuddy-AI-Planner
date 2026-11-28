package com.lukichova.lifebuddy.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import com.lukichova.lifebuddy.ui.screens.EnergyScreen
import com.lukichova.lifebuddy.ui.screens.PlanScreen
import com.lukichova.lifebuddy.ui.screens.SettingsScreen
import com.lukichova.lifebuddy.ui.screens.WeekScreen

enum class Tab(val label: String, val emoji: String, val title: String) {
    PLAN("План", "📝", "LifeBuddy"),
    WEEK("Тиждень", "📅", "Мій тиждень"),
    ENERGY("Енергія", "🔋", "Енергія і поради"),
    SETTINGS("Налаштування", "⚙️", "Налаштування"),
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LifeBuddyApp(vm: AppViewModel = viewModel()) {
    var tab by rememberSaveable { mutableStateOf(Tab.PLAN) }
    RequestNotificationPermission()

    Scaffold(
        topBar = { CenterAlignedTopAppBar(title = { Text(tab.title) }) },
        bottomBar = {
            NavigationBar {
                Tab.entries.forEach { item ->
                    NavigationBarItem(
                        selected = tab == item,
                        onClick = { tab = item },
                        icon = { Text(item.emoji) },
                        label = { Text(item.label) },
                    )
                }
            }
        },
    ) { innerPadding ->
        val modifier = Modifier.padding(innerPadding)
        androidx.compose.foundation.layout.Box(modifier) {
            when (tab) {
                Tab.PLAN -> PlanScreen(vm, onOpenEnergy = { tab = Tab.ENERGY })
                Tab.WEEK -> WeekScreen(vm, onOpenDay = { tab = Tab.PLAN })
                Tab.ENERGY -> EnergyScreen(vm, onOpenSettings = { tab = Tab.SETTINGS })
                Tab.SETTINGS -> SettingsScreen(vm)
            }
        }
    }
}

/** На Android 13+ дозвіл на сповіщення треба попросити явно. */
@Composable
private fun RequestNotificationPermission() {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
    val context = LocalContext.current
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    LaunchedEffect(Unit) {
        val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
        if (!granted) launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
}
