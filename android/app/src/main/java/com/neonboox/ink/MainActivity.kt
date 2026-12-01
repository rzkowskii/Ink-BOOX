package com.neonboox.ink

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.neonboox.ink.reminders.ReminderScheduler
import com.neonboox.ink.ui.InkApp
import com.neonboox.ink.ui.InkPalette
import com.neonboox.ink.ui.InkTheme
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { /* User response handled; reminders still schedule and will post once granted */ }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = application as InkApplication
        val initialPaperMode = app.settingsStore.loadPaperColorMode()
        InkPalette.setPaperMode(initialPaperMode)
        val windowPaperColor = InkPalette.colorsFor(initialPaperMode).paperArgb
        window.decorView.setBackgroundColor(windowPaperColor)
        @Suppress("DEPRECATION")
        window.statusBarColor = windowPaperColor
        @Suppress("DEPRECATION")
        window.navigationBarColor = windowPaperColor
        lifecycleScope.launch {
            ReminderScheduler.restoreSchedules(app)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED &&
                app.database.reminderDao().getActive().isNotEmpty()
            ) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
        setContent {
            InkTheme(paperColorMode = InkPalette.paperColorMode) {
                InkApp(app = app)
            }
        }
    }
}
