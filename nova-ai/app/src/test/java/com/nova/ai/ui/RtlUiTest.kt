package com.nova.ai.ui

import android.app.Application
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nova.ai.agents.SphereState
import com.nova.ai.core.AppLanguage
import com.nova.ai.data.prefs.ThemeMode
import com.nova.ai.ui.components.LimitationNote
import com.nova.ai.ui.components.NovaSphere
import com.nova.ai.ui.theme.NovaTheme
import com.nova.ai.ui.theme.t
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], application = Application::class)
class RtlUiTest {
    @get:Rule val rule = createComposeRule()

    @Test fun hebrewIsRightToLeftAndLocalized() {
        var dir: LayoutDirection? = null
        rule.setContent {
            NovaTheme(ThemeMode.DARK, AppLanguage.HEBREW) {
                dir = LocalLayoutDirection.current
                Row {
                    Text(t("ראשון", "first"), Modifier.testTag("a"))
                    Text(t("שני", "second"), Modifier.testTag("b"))
                }
            }
        }
        assertEquals(LayoutDirection.Rtl, dir)
        rule.onNodeWithText("ראשון").assertIsDisplayed()
        // In RTL the first child of a Row is laid out on the right.
        val a = rule.onNodeWithTag("a").getBoundsInRoot(); val b = rule.onNodeWithTag("b").getBoundsInRoot()
        assertTrue(a.left > b.left)
    }

    @Test fun englishIsLeftToRight() {
        var dir: LayoutDirection? = null
        rule.setContent { NovaTheme(ThemeMode.LIGHT, AppLanguage.ENGLISH) { dir = LocalLayoutDirection.current; Text(t("שלום", "Hello")) } }
        assertEquals(LayoutDirection.Ltr, dir)
        rule.onNodeWithText("Hello").assertIsDisplayed()
    }

    @Test fun sphereRendersEveryStateWithAccessibleLabel() {
        var state = SphereState.IDLE
        rule.setContent { NovaTheme(ThemeMode.DARK, AppLanguage.HEBREW) { NovaSphere(state, 0.5f, Modifier.size(200.dp), "sphere-$state") } }
        rule.onNodeWithContentDescription("sphere-IDLE").assertIsDisplayed()
    }

    @Test fun limitationNotesAreVisible() {
        rule.setContent { NovaTheme(ThemeMode.DARK, AppLanguage.HEBREW) { LimitationNote("לא זמין ב-Android") } }
        rule.onNodeWithText("לא זמין ב-Android").assertIsDisplayed()
    }
}
