package com.inboxiq.app.sms

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationPreferencesTest {
    @Test fun switchOffSilencesLikeAMute() {
        assertTrue(NotificationPreferences.shouldNotify(switchOn = true, muted = false))
        assertFalse("switch off", NotificationPreferences.shouldNotify(switchOn = false, muted = false))
        assertFalse("muted conversation", NotificationPreferences.shouldNotify(switchOn = true, muted = true))
        assertFalse(NotificationPreferences.shouldNotify(switchOn = false, muted = true))
    }
}
