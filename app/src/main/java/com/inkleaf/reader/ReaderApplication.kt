package com.inkleaf.reader

import android.app.Application
import com.inkleaf.reader.di.AppContainer

/**
 * Application entry point holding the shared [AppContainer].
 */
class ReaderApplication : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }
}
