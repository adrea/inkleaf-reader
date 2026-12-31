package com.inkleaf.reader.di

import android.content.Context
import com.inkleaf.reader.BuildConfig
import com.inkleaf.reader.data.local.ReaderDatabase
import com.inkleaf.reader.data.local.ReaderPreferences
import com.inkleaf.reader.data.local.UpdatePreferences
import com.inkleaf.reader.data.network.BookDownloader
import com.inkleaf.reader.data.parser.BookParserFacade
import com.inkleaf.reader.data.repository.BookRepository
import com.inkleaf.reader.data.update.AppUpdateManager
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/**
 * Manual dependency injection container scoped to the Application lifecycle.
 */
class AppContainer(context: Context) {
    private val appContext = context.applicationContext

    private val database: ReaderDatabase by lazy {
        ReaderDatabase.getInstance(appContext)
    }

    val readerPreferences: ReaderPreferences by lazy {
        ReaderPreferences(appContext)
    }

    val updatePreferences: UpdatePreferences by lazy {
        UpdatePreferences(appContext)
    }

    private val okHttpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    private val bookDownloader: BookDownloader by lazy {
        BookDownloader(
            client = okHttpClient,
            cacheDir = appContext.cacheDir
        )
    }

    private val parserFacade: BookParserFacade by lazy {
        BookParserFacade()
    }

    val bookRepository: BookRepository by lazy {
        BookRepository(
            context = appContext,
            bookDao = database.bookDao(),
            parserFacade = parserFacade,
            downloader = bookDownloader
        )
    }

    val appUpdateManager: AppUpdateManager by lazy {
        AppUpdateManager(
            client = okHttpClient,
            cacheDir = appContext.cacheDir,
            preferences = updatePreferences,
            repository = BuildConfig.GITHUB_REPO,
            currentVersionName = BuildConfig.VERSION_NAME,
            currentVersionCode = BuildConfig.VERSION_CODE
        )
    }
}
