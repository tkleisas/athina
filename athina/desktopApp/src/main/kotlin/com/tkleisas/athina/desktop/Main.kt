package com.tkleisas.athina.desktop

import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import com.tkleisas.athina.ui.App

fun main() = application {
    Window(
        onCloseRequest = ::exitApplication,
        title = "Athina — Αθηνά",
        state = rememberWindowState(width = 1280.dp, height = 880.dp),
    ) {
        App()
    }
}
