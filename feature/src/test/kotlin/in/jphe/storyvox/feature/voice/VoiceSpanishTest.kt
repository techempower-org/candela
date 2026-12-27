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

    // ---- r1 review: rows that pin each list and rule ----
    @Test fun `every Spanish synonym parses to its command`() {
        val table = mapOf(
            VoiceCommand.Play to listOf("reproduce", "reproducir", "continua", "continuar", "sigue", "seguir", "reanuda", "reanudar", "empieza"),
            VoiceCommand.Pause to listOf("pausa", "pausar", "para", "detente", "espera", "alto"),
            VoiceCommand.Next to listOf("siguiente", "siguiente capítulo", "próximo", "próximo capítulo", "salta", "salta capítulo"),
            VoiceCommand.Previous to listOf("anterior", "capítulo anterior", "atrás", "vuelve", "volver"),
            VoiceCommand.SpeedStep(true) to listOf("más rápido", "acelera", "acelerar"),
            VoiceCommand.SpeedStep(false) to listOf("más lento", "más despacio", "desacelera"),
            VoiceCommand.NowPlaying to listOf("qué se reproduce", "qué suena", "qué es esto", "qué estoy escuchando"),
            VoiceCommand.Help to listOf("ayuda", "qué puedo decir"),
        )
        for ((cmd, phrases) in table) for (p in phrases) assertEquals(p, cmd, es(p))
    }
    @Test fun `filler words are ignored`() {
        for (f in listOf("por favor pausa", "pausa por favor", "oye pausa", "hey candela pausa", "pausa ahora", "oye candela por favor pausa ahora")) {
            assertEquals(f, VoiceCommand.Pause, es(f))
        }
    }
    @Test fun `normal speed`() = assertEquals(VoiceCommand.SetSpeed(1f), es("velocidad normal"))
    @Test fun `the sleep timer is bounded to 1 to 180 minutes`() {
        assertEquals(VoiceCommand.SleepIn(180), es("duérmete en 180 minutos"))
        assertEquals(VoiceCommand.SleepIn(1), es("apágate en 1 minuto"))
        assertEquals(VoiceCommand.SleepIn(5), es("apágate en cinco minutos"))
        assertNull(es("duérmete en 181 minutos"))
        assertNull(es("duérmete en 999 minutos"))
        assertNull(es("duérmete en 0 minutos"))
    }
    @Test fun `going back without a number goes back thirty seconds, and forward needs one`() {
        assertEquals(VoiceCommand.Seek(-30), es("retrocede"))
        assertEquals(VoiceCommand.Seek(-30), es("rebobina"))
        assertEquals(VoiceCommand.Seek(-30), es("atrasa"))
        assertEquals(VoiceCommand.Seek(10), es("avanza diez segundos"))
        assertEquals(VoiceCommand.Seek(5), es("adelanta 5"))
        assertNull(es("adelanta"))
    }
    @Test fun `inverted question and exclamation marks are dropped`() {
        assertEquals(VoiceCommand.NowPlaying, es("¿qué se reproduce?"))
        assertEquals(VoiceCommand.Help, es("¿ayuda?"))
        assertEquals(VoiceCommand.Pause, es("¡pausa!"))
    }
    @Test fun `every number word seeks that many seconds`() {
        val words = mapOf(
            "un" to 1, "uno" to 1, "dos" to 2, "tres" to 3, "cuatro" to 4, "cinco" to 5, "seis" to 6, "siete" to 7, "ocho" to 8,
            "nueve" to 9, "diez" to 10, "once" to 11, "doce" to 12, "trece" to 13, "catorce" to 14, "quince" to 15,
            "dieciséis" to 16, "diecisiete" to 17, "dieciocho" to 18, "diecinueve" to 19, "veinte" to 20, "veintiuno" to 21,
            "veintidós" to 22, "veinticinco" to 25, "veintinueve" to 29, "treinta" to 30, "treinta y uno" to 31, "treinta y cinco" to 35,
            "cuarenta" to 40, "cuarenta y cinco" to 45, "cincuenta" to 50, "sesenta" to 60, "setenta" to 70, "ochenta" to 80,
            "noventa" to 90, "noventa y nueve" to 99, "cien" to 100, "ciento veinte" to 120,
        )
        for ((w, n) in words) assertEquals(w, VoiceCommand.Seek(n), es("adelanta $w segundos"))
    }
    @Test fun `a number word that is not one is not a seek`() = assertNull(es("adelanta mucho segundos"))
    @Test fun `more ways to say yes`() {
        for (y in listOf("ok", "dale", "bueno", "listo")) assertTrue(y, VoiceCommandParser.isYes(y, VoiceLanguage.Spanish))
    }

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
