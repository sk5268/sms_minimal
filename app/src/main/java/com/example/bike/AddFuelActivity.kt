package com.example.bike

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.example.ui.theme.MyApplicationTheme

/**
 * The floating "Add fuel" window opened by the home-screen widgets and the launcher shortcut.
 * It sits over whatever you were doing and closes itself after saving, so you never enter the app.
 */
class AddFuelActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MyApplicationTheme {
                // Tapping the dimmed area cancels; the card swallows its own taps.
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { finish() }
                        .statusBarsPadding()
                        .imePadding()
                        .padding(horizontal = 14.dp, vertical = 56.dp)
                ) {
                    AddFuelCard(
                        onFinished = { finish() },
                        modifier = Modifier.clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { }
                    )
                }
            }
        }
    }
}
