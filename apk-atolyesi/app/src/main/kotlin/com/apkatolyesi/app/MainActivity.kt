package com.apkatolyesi.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.apkatolyesi.app.data.SettingsRepository
import com.apkatolyesi.app.ui.AppNavHost
import com.apkatolyesi.app.ui.theme.ApkAtolyesiTheme
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    @Inject
    lateinit var settings: SettingsRepository

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent {
            ApkAtolyesiTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    val onboardingDone by settings.onboardingDone.collectAsStateWithLifecycle(initialValue = null)
                    when (val done = onboardingDone) {
                        null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                        else -> AppNavHost(showOnboarding = !done)
                    }
                }
            }
        }
    }
}
