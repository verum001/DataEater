package com.dataeater.app.actions

/** Conservative per-run bounds; never an unattended rescan loop. */
internal object SorterWorkPolicy {
    const val MAX_RUN_MS=180_000L
    const val QUEUE_RUN_MS=30*60_000L
    const val PAUSE_MS=2_000L
    fun stopReason(battery:Int,charging:Boolean,temperature:Int,thermal:Int,powerSave:Boolean):String?=when {
        thermal>=2 || temperature>=400 -> "Stopped to let the phone cool down. Try again later."
        powerSave -> "Stopped because Battery Saver is on. Try again when it is off."
        battery in 0..20 && !charging -> "Stopped to save battery. Charge the phone before trying again."
        else -> null
    }
}
