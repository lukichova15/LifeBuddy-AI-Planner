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
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.HorizontalDivider
import androidx.compose.ui.unit.dp
import com.lukichova.lifebuddy.ui.theme.Ink
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.core.content.ContextCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import com.lukichova.lifebuddy.ui.screens.EnergyScreen
import com.lukichova.lifebuddy.ui.screens.HistoryScreen
import com.lukichova.lifebuddy.ui.screens.PlanScreen
import com.lukichova.lifebuddy.ui.screens.SettingsScreen
import com.lukichova.lifebuddy.ui.screens.WeekScreen

enum class Tab(val label: String, val emoji: String, val title: String) {
    PLAN("План", "🤖", "LifeBuddy"),
    WEEK("Тиждень", "📅", "Мій тиждень"),
    ENERGY("Енергія", "🔋", "Енергія і поради"),
    SETTINGS("Налаштування", "⚙️", "Налаштування"),
    HISTORY("Історія", "🕘", "Історія"),
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LifeBuddyApp(vm: AppViewModel = viewModel()) {
    var tab by rememberSaveable { mutableStateOf(Tab.PLAN) }
    val snackbarHostState = remember { SnackbarHostState() }
    RequestNotificationPermission(vm::onNotificationPermissionResult)

    LaunchedEffect(vm.historyMessageId) {
        val message = vm.historyMessage ?: return@LaunchedEffect
        snackbarHostState.currentSnackbarData?.dismiss()
        snackbarHostState.showSnackbar(message)
        vm.consumeHistoryMessage()
    }

    val colors = MaterialTheme.colorScheme
    Scaffold(
        containerColor = colors.background,
        topBar = {
            CenterAlignedTopAppBar(
                title = { Text(tab.title, style = MaterialTheme.typography.titleLarge) },
                colors = TopAppBarDefaults.centerAlignedTopAppBarColors(
                    containerColor = colors.background,
                    titleContentColor = colors.onBackground,
                ),
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
        bottomBar = {
            // ЛР6: навігація «Бадді» — контурна лінія зверху і лілова «пігулка» обраної вкладки
            Column {
                HorizontalDivider(thickness = 2.dp, color = colors.outline)
                NavigationBar(containerColor = colors.surface, tonalElevation = 0.dp) {
                    Tab.entries.forEach { item ->
                        NavigationBarItem(
                            selected = tab == item,
                            onClick = { tab = item },
                            icon = { Text(item.emoji) },
                            label = {
                                Text(item.label, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                    style = MaterialTheme.typography.labelSmall)
                            },
                            colors = NavigationBarItemDefaults.colors(
                                indicatorColor = colors.primaryContainer,
                                selectedTextColor = colors.onSurface,
                                unselectedTextColor = colors.onSurfaceVariant,
                                selectedIconColor = Ink,
                            ),
                        )
                    }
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
                Tab.HISTORY -> HistoryScreen(vm, onOpenPlan = { tab = Tab.PLAN })
            }
        }
    }
}

/** На Android 13+ дозвіл на сповіщення треба попросити явно. ЛР7 (D44): відповідь передається у ViewModel. */
@Composable
private fun RequestNotificationPermission(onResult: (Boolean) -> Unit) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
    val context = LocalContext.current
    var asked by rememberSaveable { mutableStateOf(false) } // не питати знову після повороту екрана
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        onResult(granted)
    }
    LaunchedEffect(Unit) {
        val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
        if (!granted && !asked) {
            asked = true
            launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
}
