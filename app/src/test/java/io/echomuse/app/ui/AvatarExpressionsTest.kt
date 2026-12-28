package io.echomuse.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class AvatarExpressionsTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun avatarEmotion_containsAllTenEmotionsAndParsesCaseInsensitively() {
        assertEquals(10, AvatarEmotion.entries.size)
        assertEquals(AvatarEmotion.HAPPY, AvatarEmotion.fromName("happy"))
        assertEquals(AvatarEmotion.SURPRISED, AvatarEmotion.fromName("  SURPRISED "))
        assertEquals(AvatarEmotion.TROUBLED, AvatarEmotion.fromName("Troubled"))
        assertNull(AvatarEmotion.fromName(""))
        assertNull(AvatarEmotion.fromName("unknown_mood"))
        assertNull(AvatarEmotion.fromName(null))
    }

    @Test
    fun inferEmotionFromContext_prioritizesNightOrAsleep() {
        assertEquals(
            AvatarEmotion.SLEEPY,
            inferEmotionFromContext(
                isNightOrAsleep = true,
                callPhaseName = "ACTIVE",
                transcriptSnippet = "jajaja increíble!",
            ),
        )
    }

    @Test
    fun inferEmotionFromContext_detectsSpanishAndEnglishTranscriptEmotions() {
        assertEquals(AvatarEmotion.LAUGH, inferEmotionFromContext(false, "", "jajaja qué risa"))
        assertEquals(AvatarEmotion.LAUGH, inferEmotionFromContext(false, "", "haha that is hilarious"))
        assertEquals(AvatarEmotion.SURPRISED, inferEmotionFromContext(false, "", "¡Guau, en serio?!"))
        assertEquals(AvatarEmotion.SURPRISED, inferEmotionFromContext(false, "", "Whoa, no way"))
        assertEquals(AvatarEmotion.ANGRY, inferEmotionFromContext(false, "", "Estoy muy enfadado"))
        assertEquals(AvatarEmotion.ANGRY, inferEmotionFromContext(false, "", "That is terrible and annoying"))
        assertEquals(AvatarEmotion.SAD, inferEmotionFromContext(false, "", "Lo siento, qué pena"))
        assertEquals(AvatarEmotion.SAD, inferEmotionFromContext(false, "", "I'm sorry to hear that"))
        assertEquals(AvatarEmotion.TROUBLED, inferEmotionFromContext(false, "", "Hubo un problema técnico"))
        assertEquals(AvatarEmotion.TROUBLED, inferEmotionFromContext(false, "", "I'm worried it failed"))
        assertEquals(AvatarEmotion.SLEEPY, inferEmotionFromContext(false, "", "Buenas noches, descansa"))
        assertEquals(AvatarEmotion.SLEEPY, inferEmotionFromContext(false, "", "Goodnight, I'm so tired"))
        assertEquals(AvatarEmotion.SHY, inferEmotionFromContext(false, "", "Muchas gracias, qué amable"))
        assertEquals(AvatarEmotion.SHY, inferEmotionFromContext(false, "", "Thank you, that's so sweet"))
        assertEquals(AvatarEmotion.HAPPY, inferEmotionFromContext(false, "", "¡Genial, me encanta!"))
        assertEquals(AvatarEmotion.HAPPY, inferEmotionFromContext(false, "", "Awesome news!"))
        assertEquals(AvatarEmotion.THINKING, inferEmotionFromContext(false, "", "Déjame pensar un momento"))
        assertEquals(AvatarEmotion.THINKING, inferEmotionFromContext(false, "", "What time is the train?"))
    }

    @Test
    fun inferEmotionFromContext_fallsBackToCallPhaseAndNeutral() {
        assertEquals(AvatarEmotion.THINKING, inferEmotionFromContext(false, "CONNECTING", ""))
        assertEquals(AvatarEmotion.TROUBLED, inferEmotionFromContext(false, "ERROR", ""))
        assertEquals(AvatarEmotion.SLEEPY, inferEmotionFromContext(false, "NIGHT_DIM", ""))
        assertEquals(AvatarEmotion.NEUTRAL, inferEmotionFromContext(false, "IDLE", ""))
        assertEquals(AvatarEmotion.NEUTRAL, inferEmotionFromContext(false, "ACTIVE", "La temperatura es de 18 grados."))
    }

    @Test
    fun expressionCache_resolvesWebpOverPngAndHandlesMissingFilesSafely() {
        val dir = tempFolder.newFolder("expressions")
        val cache = AvatarExpressionCache(dir)

        assertFalse(cache.hasCustomAsset(AvatarEmotion.HAPPY))
        assertNull(cache.resolveAssetFile(AvatarEmotion.HAPPY))

        val png = File(dir, "happy.png").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        assertTrue(cache.hasCustomAsset(AvatarEmotion.HAPPY))
        assertEquals(png, cache.resolveAssetFile(AvatarEmotion.HAPPY))

        val webp = File(dir, "happy.webp").apply { writeBytes(byteArrayOf(4, 5, 6)) }
        assertEquals(webp, cache.resolveAssetFile(AvatarEmotion.HAPPY))

        // Missing file transitions should not throw and should track current emotion.
        assertNull(cache.setEmotion(AvatarEmotion.NEUTRAL))
        assertEquals(AvatarEmotion.NEUTRAL, cache.currentEmotion())
        cache.clear()
        assertNull(cache.currentEmotion())
    }
}
