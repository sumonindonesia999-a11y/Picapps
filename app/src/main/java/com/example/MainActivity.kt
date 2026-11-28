package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.ai.configureAppCheck
import com.example.data.SettingsRepository
import com.example.model.ChatSettings
import com.example.model.ThemePreference
import com.example.ui.ChatViewModel
import com.example.ui.screens.AuthScreen
import com.example.ui.screens.MainChatScreen
import com.example.ui.theme.PrismChatTheme
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // STEP 1: Configure App Check with launch intent before any UI, ViewModels, or Firebase calls
        configureAppCheck(this, intent)

        // STEP 2: Enable Edge-to-Edge UI
        enableEdgeToEdge()

        // STEP 3: Render Compose UI gated behind authentication
        setContent {
            AppContent()
        }
    }
}

@Composable
fun AppContent() {
    val context = LocalContext.current
    val settingsRepo = remember(context) { SettingsRepository(context.applicationContext) }
    val globalSettings by settingsRepo.settingsFlow.collectAsStateWithLifecycle(
        initialValue = ChatSettings()
    )

    val useDarkTheme = when (globalSettings.themePreference) {
        ThemePreference.SYSTEM -> isSystemInDarkTheme()
        ThemePreference.LIGHT -> false
        ThemePreference.DARK -> true
    }

    var currentUser by remember { mutableStateOf(Firebase.auth.currentUser) }
    DisposableEffect(Unit) {
        val listener = FirebaseAuth.AuthStateListener { auth ->
            currentUser = auth.currentUser
        }
        Firebase.auth.addAuthStateListener(listener)
        onDispose { Firebase.auth.removeAuthStateListener(listener) }
    }

    PrismChatTheme(darkTheme = useDarkTheme) {
        val user = currentUser
        if (user == null) {
            AuthScreen(
                onAuthSuccess = { currentUser = Firebase.auth.currentUser }
            )
        } else {
            val uid = user.uid
            key(uid) {
                val databaseId = remember(context) {
                    context.getString(R.string.firestore_database_id)
                }
                val chatViewModel: ChatViewModel = viewModel(
                    key = uid,
                    factory = ChatViewModel.provideFactory(
                        appContext = context.applicationContext,
                        databaseId = databaseId,
                        currentUserId = uid
                    )
                )
                MainChatScreen(
                    viewModel = chatViewModel,
                    userDisplayName = user.displayName ?: user.email?.substringBefore("@") ?: "User",
                    userEmail = user.email.orEmpty()
                )
            }
        }
    }
}
