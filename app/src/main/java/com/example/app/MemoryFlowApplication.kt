package com.example.app

import android.app.Application

/**
 * MemoryFlow Application class holding the lazy process-wide [AppContainer].
 *
 * Intentionally does NOT initialize Firebase or App Check in [onCreate] so Activities can
 * extract debug App Check tokens from their launch Intents before first Firebase access.
 */
class MemoryFlowApplication : Application() {

    val appContainer: AppContainer by lazy {
        AppContainer(this)
    }
}
