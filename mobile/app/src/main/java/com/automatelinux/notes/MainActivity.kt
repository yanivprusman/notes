package com.automatelinux.notes

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle

class MainActivity : ComponentActivity() {
    /** Text another app shared here: a new note, opened. */
    private val shared = mutableStateOf<Note?>(null)

    @OptIn(ExperimentalComposeUiApi::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) take(intent)
        setContent {
            AppTheme {
                val owner = LocalLifecycleOwner.current
                LaunchedEffect(owner) { owner.repeatOnLifecycle(Lifecycle.State.STARTED) { Store.follow() } }
                Box(Modifier.fillMaxSize().background(LocalTones.current.bg).semantics { testTagsAsResourceId = true }) {
                    NotesScreen(shared.value) { shared.value = null }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); take(intent) }

    private fun take(intent: Intent) {
        if (intent.action != Intent.ACTION_SEND) return
        val text = intent.getStringExtra(Intent.EXTRA_TEXT)?.takeIf { it.isNotBlank() } ?: return
        val n = Note(title = intent.getStringExtra(Intent.EXTRA_SUBJECT).orEmpty().take(500), doc = text.lines().map { Line(it) })
        Store.put(n)
        shared.value = n
    }
}
