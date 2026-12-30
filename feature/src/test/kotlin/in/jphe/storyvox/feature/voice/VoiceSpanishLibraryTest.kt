package `in`.jphe.storyvox.feature.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** #1909 follow-up: the library, sources and add-to-library commands in Spanish (the command vocabulary only, like the rest of #1920). */
class VoiceSpanishLibraryTest {
    private fun es(raw: String) = VoiceCommandParser.parse(raw, VoiceLanguage.Spanish)

    @Test fun `adding the playing book to the library`() {
        for (p in listOf("agrega esto a mi biblioteca", "Añade esto a mi biblioteca", "agrega este libro a la biblioteca", "guarda esto en mi biblioteca", "guarda este libro en mi biblioteca", "agrégalo a mi biblioteca", "añádelo a mi biblioteca")) {
            assertEquals("heard $p", VoiceCommand.AddThis, es(p))
        }
    }

    @Test fun `reading the library`() {
        for (p in listOf("¿Qué hay en mi biblioteca?", "qué hay en la biblioteca", "qué tengo en mi biblioteca", "qué libros tengo", "lee mi biblioteca", "lista mi biblioteca")) {
            assertEquals("heard $p", VoiceCommand.ReadLibrary, es(p))
        }
    }

    @Test fun `reading the sources that are on`() {
        for (p in listOf("¿Qué fuentes están activas?", "qué fuentes están activadas", "qué fuentes están encendidas", "qué fuentes tengo", "qué fuentes hay", "lista mis fuentes", "lee mis fuentes")) {
            assertEquals("heard $p", VoiceCommand.ReadSources, es(p))
        }
    }

    @Test fun `neighbouring Spanish phrases are unchanged`() {
        assertEquals(VoiceCommand.Pause, es("pausa"))
        assertEquals(VoiceCommand.Play, es("reproduce"))
        assertEquals(VoiceCommand.NowPlaying, es("qué se reproduce"))
        assertEquals(VoiceCommand.Help, es("qué puedo decir"))
    }

    @Test fun `half a phrase is not a command`() {
        assertNull(es("agrega esto"))
        assertNull(es("qué hay"))
        assertNull(es("biblioteca"))
        assertNull(es("qué fuentes"))
        assertNull(es("lista"))
    }

    @Test fun `the Spanish phrases are not English commands and the English ones are unchanged`() {
        assertNull(VoiceCommandParser.parse("qué hay en mi biblioteca"))
        assertNull(VoiceCommandParser.parse("agrega esto a mi biblioteca"))
        assertEquals(VoiceCommand.AddThis, VoiceCommandParser.parse("add this to my library"))
        assertEquals(VoiceCommand.ReadLibrary, VoiceCommandParser.parse("what's in my library"))
        assertEquals(VoiceCommand.ReadSources, VoiceCommandParser.parse("what sources are on"))
        assertNull(es("add this to my library"))
    }
}
