package com.example.bike

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Asks the main screen to jump to the Bike tab (home-screen widget tap). Mirrors `FinanceLaunch`. */
object BikeLaunch {
    private val _open = MutableStateFlow(false)
    val open: StateFlow<Boolean> = _open

    fun requestOpen() { _open.value = true }
    fun consume() { _open.value = false }
}
