package `in`.jphe.storyvox.feature.notes.ui

import android.content.Context
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.test.core.app.ApplicationProvider
import `in`.jphe.storyvox.feature.R
import `in`.jphe.storyvox.ui.theme.LibraryNocturneTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Voice-first prerequisite (Flow 5949d2d0, issue #1907): Android Voice Access and TalkBack say
 * "tap <label>" from the accessibility tree, so every control on the voice-notes flow must be a
 * node with a click action and a name. docs/feature-map/voice-notes.md recorded the Record button
 * missing from a uiautomator dump on v1.16.0. This pins the semantics tree (what both services
 * read) for the Notes list and the Record screen in every recording state.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36])
class NotesRecordAccessibilityTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun str(id: Int): String =
        ApplicationProvider.getApplicationContext<Context>().getString(id)

    @Test
    fun `the Notes list Record button is one clickable node named Record`() {
        composeRule.setContent {
            LibraryNocturneTheme {
                NotesListContent(
                    query = "", notes = emptyList(), onQueryChange = {}, onOpenNote = {},
                    onNewNote = {}, onRecord = {}, onDelete = {},
                )
            }
        }
        val name = str(R.string.notes_record)
        composeRule.onNode(hasClickAction() and hasContentDescription(name)).assertExists()
        assertEquals(
            "exactly one clickable Record node",
            1,
            composeRule.onAllNodesWithTextCount(name),
        )
    }

    @Test
    fun `the idle Record screen mic button is clickable and named`() {
        composeRule.setContent {
            LibraryNocturneTheme {
                RecordContent(RecordUiState(), {}, {}, {}, {}, {})
            }
        }
        composeRule.onNodeWithContentDescription(str(R.string.notes_record_start))
            .assert(hasClickAction())
    }

    @Test
    fun `the idle mic button is disabled while a note is saving and enabled again after`() {
        val state = mutableStateOf(RecordUiState(isSaving = true))
        composeRule.setContent {
            LibraryNocturneTheme {
                RecordContent(state.value, {}, {}, {}, {}, {})
            }
        }
        val mic = composeRule.onNodeWithContentDescription(str(R.string.notes_record_start))
        mic.assertIsNotEnabled()
        state.value = RecordUiState()
        composeRule.waitForIdle()
        mic.assertIsEnabled()
    }

    @Test
    fun `the recording Record screen pause and stop are clickable and named`() {
        composeRule.setContent {
            LibraryNocturneTheme {
                RecordContent(RecordUiState(isRecording = true), {}, {}, {}, {}, {})
            }
        }
        composeRule.onNodeWithContentDescription(str(R.string.notes_record_pause)).assert(hasClickAction())
        composeRule.onNodeWithContentDescription(str(R.string.notes_record_stop)).assert(hasClickAction())
    }

    @Test
    fun `the paused Record screen resume and stop are clickable and named`() {
        composeRule.setContent {
            LibraryNocturneTheme {
                RecordContent(RecordUiState(isRecording = true, isPaused = true), {}, {}, {}, {}, {})
            }
        }
        composeRule.onNodeWithContentDescription(str(R.string.notes_record_resume)).assert(hasClickAction())
        composeRule.onNodeWithContentDescription(str(R.string.notes_record_stop)).assert(hasClickAction())
    }

    private fun androidx.compose.ui.test.junit4.ComposeContentTestRule.onAllNodesWithTextCount(t: String): Int =
        this.onAllNodes(hasContentDescription(t) and hasClickAction()).fetchSemanticsNodes().size
}
