package com.lukichova.lifebuddy

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.lukichova.lifebuddy.ui.LifeBuddyApp
import com.lukichova.lifebuddy.ui.theme.LifeBuddyTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            LifeBuddyTheme {
                LifeBuddyApp()
            }
        }
    }
}
