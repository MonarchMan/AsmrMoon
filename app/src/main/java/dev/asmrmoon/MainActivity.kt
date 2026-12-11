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
    companion object { const val SHOW_PLAYER = "dev.asmrmoon.SHOW_PLAYER" }
    private val expand = mutableStateOf(false)

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.action == SHOW_PLAYER) expand.value = true
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        expand.value = savedInstanceState == null && intent.action == SHOW_PLAYER
        setContent { MoonScreen(viewModel(), expand.value) { expand.value = false } }
    }
}
