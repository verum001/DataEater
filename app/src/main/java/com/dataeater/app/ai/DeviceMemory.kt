package com.dataeater.app.ai

import android.app.ActivityManager
import android.content.Context

/** Conservative RAM admission heuristic; it cannot establish model/runtime compatibility or accuracy. */
object DeviceMemory {

    /** What the phone can tell us about its memory right now. */
    data class Info(
        val totalMegabytes: Int,
        val availableMegabytes: Int,
        val isLowMemory: Boolean,
    )

    /** The three answers a model size can get. */
    enum class Verdict {
        /** Estimated headroom is available; compatibility is still unverified. */
        COMFORTABLE,

        /** Estimated headroom is tight. */
        TIGHT,

        /** Reject this attempt under the current memory heuristic. */
        TOO_LARGE,
    }

    /**
     * Memory a model needs *on top of* its own file size, for the runtime,
     * the working buffers and the cache.
     */
    const val OVERHEAD_MEGABYTES = 700

    /**
     * The largest share of ALL a phone's memory that one model may claim.
     * Android itself needs a large part of it, and so does the user.
     */
    const val MAX_SHARE_OF_TOTAL_PERCENT = 75

    /** Asks Android what the memory situation is. */
    fun read(context: Context): Info {
        val manager = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val info = ActivityManager.MemoryInfo()
        manager.getMemoryInfo(info)

        val megabyte = 1024L * 1024L
        return Info(
            totalMegabytes = (info.totalMem / megabyte).toInt(),
            availableMegabytes = (info.availMem / megabyte).toInt(),
            isLowMemory = info.lowMemory,
        )
    }

    /**
     * Decides whether a model of [fileSizeMegabytes] can be loaded.
     *
     * This is a pure calculation, so it can be tested on the computer
     * without a phone. That matters: getting it wrong means a crash.
     */
    fun verdict(fileSizeMegabytes: Int, device: Info): Verdict {
        val needed = fileSizeMegabytes + OVERHEAD_MEGABYTES

        // A phone that is already low on memory cannot take a large model,
        // however much memory it has in total.
        if (device.isLowMemory && fileSizeMegabytes > 300) return Verdict.TOO_LARGE

        // Total memory is shared with Android itself and with every other app.
        // A model that needs more than three quarters of ALL the RAM would
        // never fit, even on a phone with nothing else running.
        if (needed > device.totalMegabytes * MAX_SHARE_OF_TOTAL_PERCENT / 100) {
            return Verdict.TOO_LARGE
        }

        return when {
            device.availableMegabytes >= needed -> Verdict.COMFORTABLE
            device.availableMegabytes * 10 >= needed * 7 -> Verdict.TIGHT
            else -> Verdict.TOO_LARGE
        }
    }

    /** A short explanation for the user, in their language. */
    fun explain(verdict: Verdict, fileSizeMegabytes: Int, device: Info): String {
        val estimate=fileSizeMegabytes+OVERHEAD_MEGABYTES
        val facts="RAM estimate: $estimate MB; ${device.availableMegabytes} MB available of ${device.totalMegabytes} MB."
        return when(verdict) {
            Verdict.COMFORTABLE -> "$facts This estimate does not verify model compatibility."
            Verdict.TIGHT -> "$facts Limited headroom; close other apps. Compatibility is not verified."
            Verdict.TOO_LARGE -> "$facts Not enough estimated headroom now. Close other apps or choose a smaller model."
        }
    }
}
