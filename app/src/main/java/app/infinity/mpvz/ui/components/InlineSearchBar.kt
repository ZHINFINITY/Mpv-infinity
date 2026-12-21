/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

package app.infinity.mpvz.ui.components

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SearchBar
import androidx.compose.material3.SearchBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.ceil
import app.infinity.mpvz.ui.preferences.components.settingsGlassContainerColor
import app.infinity.mpvz.ui.preferences.components.settingsGlassSurface
import app.infinity.mpvz.preferences.AppearancePreferences
import app.infinity.mpvz.preferences.preference.collectAsState
import org.koin.compose.koinInject

/**
 * Material 3 search bar used inline at the top of list screens.
 *
 * Wraps the M3 [SearchBar]/[SearchBarDefaults.InputField] pair in its collapsed state so
 * every screen gets proper search semantics, the IME Search action (which submits and
 * hides the keyboard) and standard M3 styling from a single component.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun InlineSearchBar(
  query: String,
  onQueryChange: (String) -> Unit,
  onSearch: (String) -> Unit,
  modifier: Modifier = Modifier,
  inputFieldModifier: Modifier = Modifier,
  placeholder: (@Composable () -> Unit)? = null,
  leadingIcon: (@Composable () -> Unit)? = null,
  trailingIcon: (@Composable () -> Unit)? = null,
  shape: Shape = SearchBarDefaults.inputFieldShape,
  tonalElevation: Dp = SearchBarDefaults.TonalElevation,
  shadowElevation: Dp = SearchBarDefaults.ShadowElevation,
  windowInsets: WindowInsets = SearchBarDefaults.windowInsets,
) {
  val keyboardController = LocalSoftwareKeyboardController.current
  val appearance = koinInject<AppearancePreferences>()
  val glass by appearance.liquidGlassSurfaces.collectAsState()
  val originalInputColors = SearchBarDefaults.inputFieldColors()
  val inputColors = if (glass) originalInputColors.copy(
    focusedContainerColor = Color.Transparent,
    unfocusedContainerColor = Color.Transparent,
    disabledContainerColor = Color.Transparent,
    errorContainerColor = Color.Transparent,
  ) else originalInputColors

  SearchBar(
    inputField = {
      SearchBarDefaults.InputField(
        query = query,
        onQueryChange = onQueryChange,
        onSearch = { submitted ->
          keyboardController?.hide()
          onSearch(submitted)
        },
        expanded = false,
        onExpandedChange = {},
        modifier = inputFieldModifier.fillMaxWidth(),
        placeholder = placeholder?.let { content -> { SingleLinePlaceholder { content() } } },
        leadingIcon = leadingIcon,
        trailingIcon = trailingIcon,
        colors = inputColors,
      )
    },
    expanded = false,
    onExpandedChange = {},
    // M3 SearchBar applied status-bar insets by default; keep that plus breathing room so
    // top-bar usages don't render under (or hug) the status bar / display cutout.
    modifier =
      Modifier
        .windowInsetsPadding(windowInsets)
        .then(modifier.settingsGlassSurface(cornerRadius = 28.dp)),
    shape = shape,
    colors = SearchBarDefaults.colors(
      containerColor = settingsGlassContainerColor(MaterialTheme.colorScheme.surfaceContainerHigh),
    ),
    tonalElevation = if (glass) 0.dp else tonalElevation,
    shadowElevation = if (glass) 0.dp else shadowElevation,
    windowInsets = WindowInsets(0.dp),
    content = {},
  )
}

/**
 * M3's input field lets a wrapping placeholder grow the whole search bar, so long hints made
 * some tabs' search boxes taller than others. Constrain the placeholder slot to one text line
 * and clip anything below it; callers should also use `maxLines = 1` with ellipsis.
 */
@Composable
private fun SingleLinePlaceholder(content: @Composable () -> Unit) {
  val style = MaterialTheme.typography.bodyLarge
  val density = LocalDensity.current
  val lineHeightPx =
    with(density) {
      val height =
        if (style.lineHeight.value > 0f) style.lineHeight.toPx() else style.fontSize.toPx() * 1.35f
      ceil(height).toInt()
    }
  Layout(
    content = content,
    modifier = Modifier.fillMaxWidth().clipToBounds(),
  ) { measurables, constraints ->
    val child = measurables.first().measure(constraints.copy(minHeight = 0))
    val height =
      minOf(child.height, lineHeightPx).coerceIn(constraints.minHeight, constraints.maxHeight)
    layout(child.width.coerceAtMost(constraints.maxWidth), height) {
      child.placeRelative(0, 0)
    }
  }
}
