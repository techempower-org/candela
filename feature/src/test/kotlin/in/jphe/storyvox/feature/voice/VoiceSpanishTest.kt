package `in`.jphe.storyvox.feature.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** #1920 item 3: the command vocabulary in Spanish, behind a language argument that defaults to English. */
class VoiceSpanishTest {
    private fun es(raw: String) = VoiceCommandParser.parse(raw, VoiceLanguage.Spanish)

    @Test fun `pausa pauses`() = assertEquals(VoiceCommand.Pause, es("pausa"))
    @Test fun `accents, capitals and punctuation do not matter`() {
        assertEquals(VoiceCommand.Play, es("Continúa."))
        assertEquals(VoiceCommand.Pause, es("¡PAUSA!"))
    }
    @Test fun `reproduce and sigue play`() {
        assertEquals(VoiceCommand.Play, es("reproduce"))
        assertEquals(VoiceCommand.Play, es("sigue"))
    }
    @Test fun `siguiente and anterior move between chapters`() {
        assertEquals(VoiceCommand.Next, es("siguiente"))
        assertEquals(VoiceCommand.Next, es("siguiente capítulo"))
        assertEquals(VoiceCommand.Previous, es("anterior"))
        assertEquals(VoiceCommand.Previous, es("capítulo anterior"))
    }
    @Test fun `faster and slower`() {
        assertEquals(VoiceCommand.SpeedStep(true), es("más rápido"))
        assertEquals(VoiceCommand.SpeedStep(false), es("más lento"))
    }
    @Test fun `help and what is playing`() {
        assertEquals(VoiceCommand.Help, es("ayuda"))
        assertEquals(VoiceCommand.NowPlaying, es("qué se reproduce"))
    }
    @Test fun `seeking by seconds`() {
        assertEquals(VoiceCommand.Seek(30), es("adelanta treinta segundos"))
        assertEquals(VoiceCommand.Seek(-30), es("retrocede treinta segundos"))
        assertEquals(VoiceCommand.Seek(-15), es("retrocede 15 segundos"))
    }
    @Test fun `a sleep timer in minutes`() = assertEquals(VoiceCommand.SleepIn(20), es("duérmete en veinte minutos"))
    @Test fun `yes and no`() {
        assertTrue(VoiceCommandParser.isYes("sí", VoiceLanguage.Spanish))
        assertTrue(VoiceCommandParser.isYes("Vale", VoiceLanguage.Spanish))
        assertTrue(VoiceCommandParser.isNo("no", VoiceLanguage.Spanish))
        assertTrue(VoiceCommandParser.isNo("cancela", VoiceLanguage.Spanish))
    }
    @Test fun `an unknown Spanish phrase is not a command`() = assertNull(es("cuéntame un chiste"))

    // controls: English is unchanged and the languages do not bleed into each other
    @Test fun `English parsing is unchanged`() {
        assertEquals(VoiceCommand.Pause, VoiceCommandParser.parse("pause"))
        assertEquals(VoiceCommand.Pause, VoiceCommandParser.parse("pause", VoiceLanguage.English))
        assertEquals(VoiceCommand.Next, VoiceCommandParser.parse("next chapter"))
    }
    @Test fun `a Spanish word is not an English command`() = assertNull(VoiceCommandParser.parse("pausa"))
    @Test fun `an English word is not a Spanish command`() = assertNull(es("pause"))
    @Test fun `English yes is not a Spanish yes and sí is not an English yes`() {
        assertFalse(VoiceCommandParser.isYes("sí"))
        assertFalse(VoiceCommandParser.isYes("yes", VoiceLanguage.Spanish))
    }
}
