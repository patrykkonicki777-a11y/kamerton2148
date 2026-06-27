package com.example.tuner432

/**
 * Strój = częstotliwość odniesienia A4. Muzyka zakładana jako A=440,
 * więc pitch = docelowe_A / 440. Tempo bez zmian.
 */
data class Tuning(val label: String, val hz: Int)

object Tunings {
    val list = listOf(
        Tuning("432 Hz", 432),
        Tuning("440 Hz \u00B7 oryginał", 440),
    )

    fun pitchFor(hz: Int): Float = hz / 440f
    fun indexForHz(hz: Int): Int = list.indexOfFirst { it.hz == hz }.let { if (it >= 0) it else 0 }
}
