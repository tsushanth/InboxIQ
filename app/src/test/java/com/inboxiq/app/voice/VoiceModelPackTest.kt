package com.inboxiq.app.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Keeps the speech model out of the install and the asset pack consistent with the code that loads it. */
class VoiceModelPackTest {
    // Gradle runs unit tests with the module directory as the working directory.
    private val root = File("..")

    @Test fun theModelIsInTheOnDemandPackAndHasTheExpectedSize() {
        val model = File(root, "${VoiceModelStore.PACK_NAME}/src/main/assets/models/${VoiceModelStore.MODEL_FILE_NAME}")
        assertEquals(VoiceModelStore.MODEL_BYTES, model.length())
        val pack = File(root, "${VoiceModelStore.PACK_NAME}/build.gradle.kts").readText()
        assertTrue(pack.contains("packName.set(\"${VoiceModelStore.PACK_NAME}\")"))
        assertTrue(pack.contains("deliveryType.set(\"on-demand\")"))
        assertTrue(File("build.gradle.kts").readText().contains("\":${VoiceModelStore.PACK_NAME}\""))
    }

    @Test fun theAppItselfShipsNoSpeechModel() {
        val bundled = File("src").walkTopDown().filter { it.isFile && it.name.startsWith("ggml-") && it.extension == "bin" }.toList()
        assertFalse("speech model inside the app module: $bundled", bundled.isNotEmpty())
    }
}
