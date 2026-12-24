package com.kreativekoala.enjoy

import android.app.Activity
import android.content.Context

interface FeedbackSink

class EmailSink(val address: String) : FeedbackSink

/** No-op stand-in with the API InboxIQ uses from the real :enjoy module. See enjoy-stub/build.gradle.kts. */
object Enjoy {
    data class Config(val appName: String, val sink: FeedbackSink)

    fun init(context: Context, config: Config) {}
    fun recordSuccess(context: Context, action: String? = null) {}
    fun lastReasons(): List<String> = emptyList()
    fun maybeShow(activity: Activity, placement: String): Boolean = false
}
