package `in`.jphe.storyvox.feature.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceDialogueTest {
    private val facts = VoicePlayerFacts("Mother of Learning", "Chapter 12", isPlaying = true)

    @Test fun `known phrases parse whole, filler words ignored`() {
        assertEquals(VoiceCommand.Pause, VoiceCommandParser.parse("Please pause"))
        assertEquals(VoiceCommand.Play, VoiceCommandParser.parse("Hey Candela, play."))
        assertEquals(VoiceCommand.Seek(-30), VoiceCommandParser.parse("skip back thirty seconds"))
    }

    @Test fun `bare back is the previous chapter, back N is a seek`() {
        assertEquals(VoiceCommand.Previous, VoiceCommandParser.parse("back"))
        assertEquals(VoiceCommand.Seek(-10), VoiceCommandParser.parse("rewind back ten seconds"))
        assertEquals(VoiceCommand.Seek(-30), VoiceCommandParser.parse("skip back"))
        assertEquals(VoiceCommand.Seek(45), VoiceCommandParser.parse("skip forward 45 seconds"))
    }

    @Test fun `sleep and speed forms`() {
        assertEquals(VoiceCommand.SleepIn(20), VoiceCommandParser.parse("sleep in twenty minutes"))
        assertEquals(VoiceCommand.SleepIn(15), VoiceCommandParser.parse("sleep timer 15"))
        assertEquals(VoiceCommand.SleepEndOfChapter, VoiceCommandParser.parse("sleep at end of chapter"))
        assertEquals(VoiceCommand.SetSpeed(1.5f), VoiceCommandParser.parse("speed 1.5"))
        assertEquals(VoiceCommand.SetSpeed(1.25f), VoiceCommandParser.parse("set speed to 1 point 25"))
        assertNull("out of range is not a command", VoiceCommandParser.parse("speed 9"))
        assertNull(VoiceCommandParser.parse("sleep in 999 minutes"))
    }

    @Test fun `noise and half phrases do nothing`() {
        assertNull(VoiceCommandParser.parse("uh the weather is nice"))
        assertNull(VoiceCommandParser.parse("play the next thing after dinner"))
        assertNull(VoiceCommandParser.parse(""))
        assertEquals(VoiceTurn.Say(VoiceDialogue.DIDNT_UNDERSTAND), VoiceDialogue.hear("banana", facts))
        assertEquals(VoiceTurn.Say("I did not hear anything."), VoiceDialogue.hear(null, facts))
    }

    @Test fun `a question is answered at once, never confirmed`() {
        assertEquals(VoiceTurn.Say("Playing Mother of Learning, Chapter 12."), VoiceDialogue.hear("what is playing", facts))
        assertEquals(VoiceTurn.Say("Nothing is playing."), VoiceDialogue.hear("what is playing", VoicePlayerFacts()))
        assertEquals(VoiceTurn.Say(VoiceDialogue.HELP), VoiceDialogue.hear("help", facts))
        assertEquals(VoiceTurn.Say("Playing Mother of Learning, Chapter 12."), VoiceDialogue.hear("now playing", facts))
        assertEquals(VoiceCommand.Play, VoiceCommandParser.parse("play now"))
    }

    @Test fun `a state change is repeated back and needs a yes`() {
        val t = VoiceDialogue.hear("sleep in twenty minutes", facts)
        assertEquals(VoiceTurn.Confirm("Sleep in 20 minutes. Say yes.", VoiceCommand.SleepIn(20)), t)
        assertEquals(
            VoiceTurn.Do(VoiceCommand.SleepIn(20), "Sleeping in 20 minutes."),
            VoiceDialogue.confirm("yes", VoiceCommand.SleepIn(20)),
        )
    }

    @Test fun `no, noise or silence after a repeat-back cancels and does nothing`() {
        for (h in listOf("no", "cancel", "banana", "", null)) {
            assertEquals("heard $h", VoiceTurn.Say(VoiceDialogue.CANCELLED), VoiceDialogue.confirm(h, VoiceCommand.Pause))
        }
    }

    @Test fun `every confirmable command has a repeat-back and a done line, both one sentence`() {
        val all = listOf(
            VoiceCommand.Play, VoiceCommand.Pause, VoiceCommand.Next, VoiceCommand.Previous, VoiceCommand.Seek(-30),
            VoiceCommand.Seek(30), VoiceCommand.SetSpeed(1.5f), VoiceCommand.SpeedStep(true), VoiceCommand.SpeedStep(false),
            VoiceCommand.SleepIn(10), VoiceCommand.SleepEndOfChapter, VoiceCommand.CancelSleep,
            VoiceCommand.PlayBriefing, VoiceCommand.StopBriefing,
        )
        for (c in all) {
            assertTrue(VoiceDialogue.repeatBack(c).endsWith("Say yes."))
            assertTrue(VoiceDialogue.done(c).isNotBlank())
        }
    }
}
