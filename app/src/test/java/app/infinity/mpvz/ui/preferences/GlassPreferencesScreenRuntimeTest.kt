/* Copyright (c) 2026 ZHINFINITY. See LICENSE for project-specific terms. */
package app.infinity.mpvz.ui.preferences

import android.app.Application
import android.content.Context
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.rememberNavBackStack
import app.infinity.mpvz.R
import app.infinity.mpvz.preferences.AppearancePreferences
import app.infinity.mpvz.preferences.preference.AndroidPreferenceStore
import app.infinity.mpvz.presentation.Screen
import app.infinity.mpvz.ui.theme.MpvInfinityTheme
import app.infinity.mpvz.ui.utils.LocalBackStack
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Exercises the actual Liquid glass screen on software/native Robolectric Skia: the preview is
 * pinned above the options, so scrolling the sliders must leave it on screen, unchanged.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "w360dp-h640dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class GlassPreferencesScreenRuntimeTest {
  @get:Rule val composeRule = createComposeRule()
  private lateinit var appearance: AppearancePreferences

  @Before
  fun installActualPreferences() {
    val context = RuntimeEnvironment.getApplication()
    val store = context.getSharedPreferences("glass-preferences-runtime", Context.MODE_PRIVATE)
    store.edit().clear().commit()
    appearance = AppearancePreferences(AndroidPreferenceStore(context, store))
    startKoin { modules(module { single { appearance } }) }
  }

  @After
  fun closePreferences() {
    stopKoin()
  }

  @Test
  fun livePreviewStaysPinnedWhileGlassSettingsScroll() {
    val label = RuntimeEnvironment.getApplication().getString(R.string.settings_appearance_highlight_strength)
    composeRule.setContent {
      MpvInfinityTheme(showCustomThemeBackdrop = false) {
        @Suppress("UNCHECKED_CAST")
        val backstack = rememberNavBackStack(GlassPreferencesScreen) as NavBackStack<Screen>
        CompositionLocalProvider(LocalBackStack provides backstack) {
          GlassPreferencesScreen.Content()
        }
      }
    }

    val pinned = previewBounds()

    // The last slider lives well below the fold; reaching it must scroll only the options.
    composeRule.onNodeWithText(label).performScrollTo().assertIsDisplayed()
    composeRule.onNodeWithTag(GlassPreviewPinnedTag).assertIsDisplayed()
    assertSameBounds(pinned, previewBounds())
  }

  @Test
  fun pinnedPreviewStaysVisibleWithGlassOff() {
    composeRule.runOnIdle { appearance.liquidGlassSurfaces.set(false) }
    composeRule.setContent {
      MpvInfinityTheme(showCustomThemeBackdrop = false) {
        @Suppress("UNCHECKED_CAST")
        val backstack = rememberNavBackStack(GlassPreferencesScreen) as NavBackStack<Screen>
        CompositionLocalProvider(LocalBackStack provides backstack) {
          GlassPreferencesScreen.Content()
        }
      }
    }

    val pinned = previewBounds()
    val lastLabel = RuntimeEnvironment.getApplication().getString(R.string.settings_appearance_highlight_strength)
    composeRule.onNodeWithText(lastLabel).performScrollTo().assertIsDisplayed()
    assertSameBounds(pinned, previewBounds())
  }

  private fun previewBounds(): Rect {
    val node = composeRule.onNodeWithTag(GlassPreviewPinnedTag).assertIsDisplayed()
    val bounds = node.fetchSemanticsNode().boundsInRoot
    assertTrue("preview must occupy the pinned header", bounds.height > 0f)
    return bounds
  }

  private fun assertSameBounds(expected: Rect, actual: Rect) {
    assertEquals(expected.left, actual.left, 0.5f)
    assertEquals(expected.top, actual.top, 0.5f)
    assertEquals(expected.right, actual.right, 0.5f)
    assertEquals(expected.bottom, actual.bottom, 0.5f)
  }
}
