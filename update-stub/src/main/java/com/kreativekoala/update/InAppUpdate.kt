package com.kreativekoala.update

import android.app.Application
import androidx.activity.ComponentActivity

/** No-op stand-in with the API InboxIQ uses from the real :update module. See update-stub/build.gradle.kts. */
object InAppUpdate {
    data class Config(
        val analytics: ((name: String, params: Map<String, String>) -> Unit)? = null,
        val whatsNew: Boolean = true,
        val remoteFlag: Boolean = true,
    )

    fun init(application: Application, config: Config = Config()) {}
    fun onHomeResumed(activity: ComponentActivity, showWhatsNew: Boolean = true): Boolean = false
    fun onHomeLeft() {}
    fun noteCalmMoment() {}
}
