package com.neonboox.ink

import android.app.Application
import android.content.Context
import com.neonboox.ink.ai.GatewayClient
import com.neonboox.ink.ai.InkwellMemoryEngine
import com.neonboox.ink.ai.SettingsStore
import com.neonboox.ink.data.BackupManager
import com.neonboox.ink.data.InkDatabase
import com.neonboox.ink.data.InkRepository
import com.neonboox.ink.docs.DocumentImporter
import com.neonboox.ink.epd.BooxEpdController
import com.neonboox.ink.ink.DigitalInkEngine
import com.neonboox.ink.reminders.ReminderScheduler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class InkApplication : Application() {
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /**
     * The Diary page the user left before it was answered (written, or sent and still waiting).
     * Kept in memory so leaving the Diary never loses it; the Diary puts it back when reopened.
     */
    @Volatile var diaryDraftStrokes: List<com.neonboox.ink.ink.VectorStroke> = emptyList()

    val database: InkDatabase by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        InkDatabase.getInstance(this)
    }
    val repository: InkRepository by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        InkRepository(database)
    }
    val settingsStore: SettingsStore by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        SettingsStore(this)
    }
    val gatewayClient: GatewayClient by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        GatewayClient(settingsStore)
    }
    val digitalInkEngine: DigitalInkEngine by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        DigitalInkEngine("en-US")
    }
    val memoryEngine: InkwellMemoryEngine by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        InkwellMemoryEngine(repository)
    }
    val backupManager: BackupManager by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        BackupManager(this, database)
    }
    val documentImporter: DocumentImporter by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        DocumentImporter(this)
    }

    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(base)
        // Must run before any ONYX SDK class loads: the SDK resolves its firmware methods once,
        // at class-init time, and never retries.
        BooxEpdController.unlockOnyxFramework()
    }

    override fun onCreate() {
        super.onCreate()
        // Warm up Keystore/EncryptedSharedPreferences & notification channel off the main thread
        appScope.launch {
            settingsStore.warmUp()
            ReminderScheduler.ensureChannel(this@InkApplication)
        }
    }
}
