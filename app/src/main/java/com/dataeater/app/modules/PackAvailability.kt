package com.dataeater.app.modules

import android.content.Context

/** Availability in the selector is independent of files and saved chat selection. */
class PackAvailability(context:Context) {
    private val preferences=context.getSharedPreferences("pack-availability",Context.MODE_PRIVATE)
    fun enabled(fingerprint:String)=!preferences.getBoolean(fingerprint,false)
    fun set(fingerprint:String,enabled:Boolean) {
        require(fingerprint.matches(Regex("[a-f0-9]{64}")))
        require(preferences.edit().apply{if(enabled)remove(fingerprint) else putBoolean(fingerprint,true)}.commit()){ "Could not save pack availability." }
    }
}
