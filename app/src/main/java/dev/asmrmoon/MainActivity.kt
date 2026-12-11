package dev.asmrmoon

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.mutableStateOf
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.asmrmoon.ui.navigation.MoonScreen

class MainActivity : ComponentActivity() {
    companion object {
        const val SHOW_PLAYER = "dev.asmrmoon.SHOW_PLAYER"
        const val SHOW_INBOX = "dev.asmrmoon.SHOW_INBOX"
    }
    private val expand = mutableStateOf(false)
    private val inbox = mutableStateOf(false)

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        expand.value = intent.action == SHOW_PLAYER
        inbox.value = intent.action == SHOW_INBOX
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        expand.value = savedInstanceState == null && intent.action == SHOW_PLAYER
        inbox.value = savedInstanceState == null && intent.action == SHOW_INBOX
        setContent { MoonScreen(viewModel(), expand.value, inbox.value) { expand.value = false; inbox.value = false } }
    }
}
