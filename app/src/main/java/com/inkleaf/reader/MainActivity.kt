package com.inkleaf.reader

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.inkleaf.reader.ui.bookshelf.BookshelfScreen
import com.inkleaf.reader.ui.bookshelf.BookshelfViewModel
import com.inkleaf.reader.ui.reader.ReaderScreen
import com.inkleaf.reader.ui.reader.ReaderViewModel
import com.inkleaf.reader.ui.theme.InkLeafReaderTheme

/**
 * Main entry activity hosting Compose navigation between bookshelf and reader screens,
 * as well as handling external VIEW / SEND intents for TXT and EPUB files.
 */
class MainActivity : ComponentActivity() {

    private val externalImportViewModel: ExternalImportViewModel by viewModels {
        val container = (application as ReaderApplication).container
        ExternalImportViewModel.provideFactory(container.bookRepository)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        if (savedInstanceState == null) {
            handleExternalIntent(intent)
        }

        val container = (application as ReaderApplication).container

        setContent {
            InkLeafReaderTheme {
                val navController = rememberNavController()
                val isImportingExternal by externalImportViewModel.isImporting.collectAsStateWithLifecycle()

                LaunchedEffect(Unit) {
                    externalImportViewModel.events.collect { event ->
                        when (event) {
                            is ExternalImportEvent.OpenBook -> {
                                val message = if (event.alreadyExisted) {
                                    "书架已存在《${event.title}》，已直接打开"
                                } else {
                                    "已导入并打开《${event.title}》"
                                }
                                Toast.makeText(this@MainActivity, message, Toast.LENGTH_SHORT).show()

                                val currentBookId = navController.currentBackStackEntry
                                    ?.arguments
                                    ?.getString(ARG_BOOK_ID)
                                if (currentBookId != event.bookId) {
                                    navController.navigate(readerRoute(event.bookId)) {
                                        popUpTo(ROUTE_BOOKSHELF) { inclusive = false }
                                        launchSingleTop = true
                                    }
                                }
                            }

                            is ExternalImportEvent.ShowError -> {
                                Toast.makeText(this@MainActivity, event.message, Toast.LENGTH_LONG).show()
                            }
                        }
                    }
                }

                Box(modifier = Modifier.fillMaxSize()) {
                    NavHost(
                        navController = navController,
                        startDestination = ROUTE_BOOKSHELF
                    ) {
                        composable(ROUTE_BOOKSHELF) {
                            val bookshelfViewModel: BookshelfViewModel = viewModel(
                                factory = BookshelfViewModel.provideFactory(
                                    repository = container.bookRepository,
                                    appUpdateManager = container.appUpdateManager
                                )
                            )
                            BookshelfScreen(
                                viewModel = bookshelfViewModel,
                                onOpenBook = { bookId ->
                                    navController.navigate(readerRoute(bookId))
                                }
                            )
                        }

                        composable(
                            route = ROUTE_READER,
                            arguments = listOf(
                                navArgument(ARG_BOOK_ID) { type = NavType.StringType }
                            )
                        ) { backStackEntry ->
                            val bookId = backStackEntry.arguments?.getString(ARG_BOOK_ID).orEmpty()
                            val readerViewModel: ReaderViewModel = viewModel(
                                factory = ReaderViewModel.provideFactory(
                                    bookId = bookId,
                                    repository = container.bookRepository,
                                    preferences = container.readerPreferences
                                )
                            )
                            ReaderScreen(
                                viewModel = readerViewModel,
                                onNavigateBack = { navController.popBackStack() }
                            )
                        }
                    }

                    if (isImportingExternal) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.32f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                tonalElevation = 6.dp
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 18.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                                ) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(22.dp),
                                        strokeWidth = 2.5.dp
                                    )
                                    Text(
                                        text = "正在导入书籍...",
                                        style = MaterialTheme.typography.bodyMedium
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleExternalIntent(intent)
    }

    private fun handleExternalIntent(intent: Intent?) {
        val request = ExternalBookIntentParser.parse(intent) ?: return
        ExternalBookIntentParser.consume(intent)
        externalImportViewModel.handleRequest(request)
    }

    companion object {
        private const val ROUTE_BOOKSHELF = "bookshelf"
        private const val ARG_BOOK_ID = "bookId"
        private const val ROUTE_READER = "reader/{$ARG_BOOK_ID}"

        private fun readerRoute(bookId: String): String = "reader/${Uri.encode(bookId)}"
    }
}
