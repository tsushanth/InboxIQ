package com.kreativekoala.ratingkit

import android.app.Activity
import android.content.Context

/** No-op stand-in with the API InboxIQ uses from the real RatingKit module. See ratingkit-stub/build.gradle.kts. */
object RatingKit {
    fun init(context: Context, appId: String, config: RatingPolicy.Config = RatingPolicy.Config()) {}
    fun trackAppOpen(activity: Activity?) {}
    fun trackAction(activity: Activity?) {}
    fun recordSuccess(context: Context) {}
    fun askIfPending(activity: Activity?) {}
    fun askedThisSession(): Boolean = false
    fun reportError() {}
}

/** Stand-in for the real policy config: only the fields InboxIQ sets. */
object RatingPolicy {
    data class Config(
        val minMoments: Int = 2,
        val minDaysSinceFirstOpen: Int = 2,
    )
}
