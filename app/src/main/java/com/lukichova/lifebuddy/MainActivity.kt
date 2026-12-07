package com.lukichova.lifebuddy

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import com.lukichova.lifebuddy.ui.AppViewModel
import com.lukichova.lifebuddy.ui.LifeBuddyApp
import com.lukichova.lifebuddy.ui.theme.LifeBuddyTheme

class MainActivity : ComponentActivity() {
    private val vm: AppViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            LifeBuddyTheme {
                LifeBuddyApp(vm)
            }
        }
    }

    // ЛР7 (D44): після повернення з налаштувань Android перевірити, чи дозволили сповіщення
    override fun onResume() {
        super.onResume()
        vm.refreshNotificationPermission()
    }
}
