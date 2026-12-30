/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

package app.infinity.mpvz.ui.browser

import androidx.compose.foundation.interaction.collectIsDraggedAsState
import app.infinity.mpvz.ui.theme.browserGlassSceneSource
import android.annotation.SuppressLint
import android.content.res.Configuration
import app.infinity.mpvz.ui.theme.BrowserGlassSurface
import app.infinity.mpvz.ui.theme.rememberBrowserGlassMotionAllowed
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import androidx.compose.ui.util.lerp
import kotlin.math.roundToInt
import app.infinity.mpvz.R
import app.infinity.mpvz.preferences.AppearancePreferences
import app.infinity.mpvz.preferences.MediaServerPreferences
import app.infinity.mpvz.preferences.MusicSourceProvider
import app.infinity.mpvz.preferences.preference.collectAsState
import app.infinity.mpvz.presentation.Screen
import app.infinity.mpvz.ui.browser.folderlist.FolderListScreen
import app.infinity.mpvz.ui.browser.music.MusicLibraryContent
import app.infinity.mpvz.ui.browser.networkstreaming.NetworkStreamingScreen
import app.infinity.mpvz.ui.browser.playlist.PlaylistScreen
import app.infinity.mpvz.ui.browser.recentlyplayed.RecentlyPlayedScreen
import app.infinity.mpvz.ui.icons.Icon
import app.infinity.mpvz.ui.icons.Icons
import app.infinity.mpvz.ui.theme.AppMotion
import app.infinity.mpvz.ui.theme.CleanFrostedGlassPolicy
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import org.koin.compose.koinInject

@Serializable
object MainScreen : Screen {
  internal enum class MainTab {
    HOME,
    MUSIC,
    RECENTS,
    PLAYLISTS,
    NETWORK,
    JELLYFIN,
    NAVIDROME,
    AUDIOBOOKS,
    PROFILE,
  }

  // Use a companion object to store state more persistently
  private var persistentSelectedTab: MainTab = MainTab.HOME

  /**
   * Update selection state and navigation bar visibility
   * This method should be called whenever selection changes
   */
  fun updateSelectionState(
    isInSelectionMode: Boolean,
    isOnlyVideosSelected: Boolean,
    selectionManager: Any?,
  ) {
    NavigationBarState.updateSelectionState(
      inSelectionMode = isInSelectionMode,
      onlyVideos = isOnlyVideosSelected,
    )
  }

  /**
   * Update permission state to control FAB visibility
   */
  fun updatePermissionState(isDenied: Boolean) {
    NavigationBarState.updatePermissionState(isDenied)
  }

  /**
   * Get current permission denied state
   */
  fun getPermissionDeniedState(): Boolean = NavigationBarState.isPermissionDenied

  /**
   * Update bottom navigation bar visibility based on floating bottom bar state
   */
  fun updateBottomBarVisibility(shouldShow: Boolean) {
    NavigationBarState.updateBottomBarVisibility(shouldShow)
  }

  @SuppressLint("ComposableNaming")
  @Composable
  override fun Content() {
    val appearancePreferences = koinInject<AppearancePreferences>()
    val mediaServerPreferences = koinInject<MediaServerPreferences>()
    val showHomeTab by appearancePreferences.showHomeTab.collectAsState()
    val showMusicTab by appearancePreferences.showMusicTab.collectAsState()
    val liquidGlassSurfacesForBrowser by appearancePreferences.liquidGlassSurfaces.collectAsState()
    val showRecentsTab by appearancePreferences.showRecentsTab.collectAsState()
    val showNetworkTab by appearancePreferences.showNetworkTab.collectAsState()
    val showJellyfinTab by appearancePreferences.showJellyfinTab.collectAsState()
    val showNavidromeTab by appearancePreferences.showNavidromeTab.collectAsState()
    val showAudiobooksTab by appearancePreferences.showAudiobooksTab.collectAsState()
    val showProfileTab by appearancePreferences.showProfileTab.collectAsState()
    val musicSourceProvider by mediaServerPreferences.musicSourceProvider.collectAsState()
    // Selection actions replace the navigation pill instead of stacking above it; OR-ing the
    // live selection flag keeps the pill hidden even if another screen's bottom-bar visibility
    // update reset shouldHideNavigationBar while a long-press selection is active.
    val hideNavigationBar = NavigationBarState.shouldHideNavigationBar || NavigationBarState.isInSelectionMode
    val isPermissionDenied = NavigationBarState.isPermissionDenied
    val isDualPaneFolderSelected = NavigationBarState.isDualPaneFolderSelected
    val isMiniPlayerVisible = NavigationBarState.isMiniPlayerVisible

    val visibleTabs =
      remember(
        showHomeTab,
        showMusicTab,
        showRecentsTab,
        showNetworkTab,
        showJellyfinTab,
        showNavidromeTab,
        showAudiobooksTab,
        showProfileTab,
      ) {
        buildList {
          if (showHomeTab) add(MainTab.HOME)
          if (showMusicTab) add(MainTab.MUSIC)
          if (showJellyfinTab) add(MainTab.JELLYFIN)
          if (showNavidromeTab) add(MainTab.NAVIDROME)
          if (showAudiobooksTab) add(MainTab.AUDIOBOOKS)
          if (showProfileTab) add(MainTab.PROFILE)
        }
      }

    // Track whether the floating pill nav bar is on screen so the mini player can
    // sit at the very bottom when navigating to screens without it.
    DisposableEffect(Unit) {
      onDispose {
        NavigationBarState.isNavBarVisible = false
      }
    }
    SideEffect {
      NavigationBarState.isNavBarVisible = !hideNavigationBar && visibleTabs.isNotEmpty() && !isPermissionDenied
    }

    val coroutineScope = rememberCoroutineScope()

    val initialPageIndex =
      remember(visibleTabs) {
        visibleTabs.indexOf(persistentSelectedTab).coerceAtLeast(0)
      }

    val pagerState =
      rememberPagerState(
        initialPage = initialPageIndex,
        pageCount = { visibleTabs.size },
      )
    val pageStateHolder = rememberSaveableStateHolder()
    var tabNavigationJob by remember { mutableStateOf<Job?>(null) }

    LaunchedEffect(pagerState, visibleTabs) {
      tabNavigationJob?.cancelAndJoin()
      tabNavigationJob = null
      if (visibleTabs.isEmpty()) {
        persistentSelectedTab = MainTab.HOME
        return@LaunchedEffect
      }

      val restorePage = visibleTabs.indexOf(persistentSelectedTab).takeIf { it >= 0 } ?: 0
      val isRestorePageSettled =
        pagerState.settledPage == restorePage &&
          pagerState.currentPage == restorePage &&
          pagerState.currentPageOffsetFraction == 0f
      if (!isRestorePageSettled && !pagerState.isScrollInProgress) {
        pagerState.scrollToPage(restorePage)
      }

      snapshotFlow { pagerState.settledPage }
        .collect { page ->
          visibleTabs.getOrNull(page)?.let { settledTab ->
            persistentSelectedTab = settledTab
            if (settledTab != MainTab.HOME) {
              NavigationBarState.isDualPaneFolderSelected = false
            }
          }
        }
    }

    val targetPage = pagerState.targetPage.coerceIn(0, (visibleTabs.size - 1).coerceAtLeast(0))
    val selectedTab = visibleTabs.getOrNull(targetPage) ?: visibleTabs.firstOrNull() ?: MainTab.HOME

    val onTabSelected: (MainScreen.MainTab) -> Unit = { tab ->
      val targetIndex = visibleTabs.indexOf(tab)
      val isAlreadySettled =
        targetIndex >= 0 &&
          pagerState.settledPage == targetIndex &&
          !pagerState.isScrollInProgress &&
          pagerState.currentPageOffsetFraction == 0f
      if (targetIndex >= 0) {
        tabNavigationJob?.cancel()
        if (!isAlreadySettled) {
            tabNavigationJob =
            coroutineScope.launch {
              // The lens is independent of destination composition. Give it one
              // frame before a distant page can initialise heavy view-model/list UI.
              withFrameNanos { }
              if (kotlin.math.abs(targetIndex - pagerState.settledPage) > 1) {
                // Animating across three or more pages composes every page in between
                // (Jellyfin, Navidrome, library lists), which made distant tab switches
                // crawl. Far tabs switch instantly; neighbours still glide.
                pagerState.scrollToPage(targetIndex)
              } else {
                pagerState.animateScrollToPage(
                  page = targetIndex,
                  animationSpec =
                    spring(
                      dampingRatio = Spring.DampingRatioNoBouncy,
                      stiffness = Spring.StiffnessMedium,
                    ),
                )
              }
            }
        }
      }
    }

    val pagerFlingBehavior =
      androidx.compose.foundation.pager.PagerDefaults.flingBehavior(
        state = pagerState,
        snapPositionalThreshold = 0.2f,
        snapAnimationSpec =
          spring(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = Spring.StiffnessMedium,
          ),
      )

    val mainNavBar = @Composable { modifier: Modifier ->
      ExpressivePillNavigationBar(
        visibleTabs = visibleTabs,
        selectedTab = selectedTab,
        onTabSelected = onTabSelected,
        pagerState = pagerState,
        modifier = modifier,
      )
    }

    val configuration = androidx.compose.ui.platform.LocalConfiguration.current

    val isPortrait = configuration.orientation == Configuration.ORIENTATION_PORTRAIT
    val isTablet = configuration.smallestScreenWidthDp >= 600
    val isLandscape = configuration.orientation == Configuration.ORIENTATION_LANDSCAPE

    // On portrait phones the edge-to-edge mini player sits above the pill nav bar,
    // so screens/FABs must clear it.
    val miniPlayerNavClearance = if (isMiniPlayerVisible && isPortrait && !isTablet) 96.dp else 0.dp
    val contentBottomPadding = remember(miniPlayerNavClearance) { 88.dp + miniPlayerNavClearance }
    val context = androidx.compose.ui.platform.LocalContext.current
    val jellyfinViewModel: app.infinity.mpvz.ui.browser.jellyfin.JellyfinViewModel =
      androidx.lifecycle.viewmodel.compose.viewModel(
        key = "main-jellyfin",
        factory =
          app.infinity.mpvz.ui.browser.jellyfin.JellyfinViewModel.factory(
            context.applicationContext as android.app.Application,
          ),
      )
    val sharedMusicJellyfinViewModel: app.infinity.mpvz.ui.browser.jellyfin.JellyfinViewModel =
      androidx.lifecycle.viewmodel.compose.viewModel(
        key = "shared-music-jellyfin",
        factory =
          app.infinity.mpvz.ui.browser.jellyfin.JellyfinViewModel.factory(
            context.applicationContext as android.app.Application,
          ),
      )
    val navidromeViewModel: app.infinity.mpvz.ui.browser.navidrome.NavidromeViewModel =
      androidx.lifecycle.viewmodel.compose.viewModel(
        factory =
          app.infinity.mpvz.ui.browser.navidrome.NavidromeViewModel.factory(
            context.applicationContext as android.app.Application,
          ),
      )

    // Record only browser content, never a parent containing its own navigation lenses.
    app.infinity.mpvz.ui.theme.BrowserGlassSceneHost(
      enabled = liquidGlassSurfacesForBrowser && !hideNavigationBar && visibleTabs.isNotEmpty() && !isPermissionDenied,
    ) {
    Scaffold(
      modifier = Modifier.fillMaxSize(),
    ) { paddingValues ->
      app.infinity.mpvz.ui.theme.BrowserGlassRouteContentHost(
        enabled = liquidGlassSurfacesForBrowser,
        routeContent = {
        if (visibleTabs.isEmpty()) {
          CompositionLocalProvider(
            LocalNavigationBarHeight provides contentBottomPadding,
            LocalMainNavigationBar provides mainNavBar,
          ) {
            FolderListScreen.Content()
          }
        } else {
          CompositionLocalProvider(
            LocalNavigationBarHeight provides contentBottomPadding,
            LocalMainNavigationBar provides mainNavBar,
          ) {
            HorizontalPager(
              state = pagerState,
              modifier = Modifier.fillMaxSize(),
              beyondViewportPageCount = 1,
              flingBehavior = pagerFlingBehavior,
              userScrollEnabled = !isPermissionDenied,
            ) { page ->
              val tab = visibleTabs.getOrNull(page) ?: return@HorizontalPager
              // Pages past the viewport window are disposed, which threw away scroll position,
              // the selected music tab and search text, so returning to a tab looked like a
              // refresh. Saveable state keeps them alive for as long as the browser lives.
              pageStateHolder.SaveableStateProvider(tab.name) {
              when (tab) {
                MainTab.HOME -> FolderListScreen.Content()
                MainTab.MUSIC -> when (musicSourceProvider) {
                  MusicSourceProvider.LOCAL -> MusicLibraryContent()
                  MusicSourceProvider.JELLYFIN ->
                    app.infinity.mpvz.ui.browser.jellyfin.JellyfinContent(
                      viewModel = sharedMusicJellyfinViewModel,
                      isMusicOnlyMode = true,
                    )
                  MusicSourceProvider.NAVIDROME ->
                    app.infinity.mpvz.ui.browser.navidrome.NavidromeContent(
                      viewModel = navidromeViewModel,
                      isMusicOnlyMode = true,
                    )
                }
                MainTab.RECENTS -> RecentlyPlayedScreen.Content()
                MainTab.PLAYLISTS -> PlaylistScreen.Content()
                MainTab.NETWORK -> NetworkStreamingScreen.Content()
                MainTab.JELLYFIN -> app.infinity.mpvz.ui.browser.jellyfin.JellyfinContent(viewModel = jellyfinViewModel)
                MainTab.NAVIDROME -> app.infinity.mpvz.ui.browser.navidrome.NavidromeContent(viewModel = navidromeViewModel)
                MainTab.AUDIOBOOKS -> app.infinity.mpvz.ui.browser.audiobooks.AudiobookLibraryScreen.Content()
                MainTab.PROFILE -> app.infinity.mpvz.ui.browser.profile.ProfileScreen.Content()
              }
              }
            }
          }
        }

        // Browser source ends here; navigation cannot capture itself.

        },
        navigationContent = {
        // Animated bottom navigation bar with slide animations
        AnimatedVisibility(
          visible = !hideNavigationBar && visibleTabs.isNotEmpty() && !isPermissionDenied,
          enter =
            slideInVertically(
              animationSpec =
                spring(
                  dampingRatio = AppMotion.Spatial.ExpressiveDp.dampingRatio,
                  stiffness = AppMotion.Spatial.ExpressiveDp.stiffness,
                ),
              initialOffsetY = { fullHeight -> fullHeight * 2 },
            ) + fadeIn(),
          exit =
            slideOutVertically(
              animationSpec =
                spring(
                  dampingRatio = androidx.compose.animation.core.Spring.DampingRatioNoBouncy,
                  stiffness = androidx.compose.animation.core.Spring.StiffnessMedium,
                ),
              targetOffsetY = { fullHeight -> fullHeight * 2 },
            ) + fadeOut(),
          modifier =
            Modifier
              .fillMaxWidth()
              .align(Alignment.BottomStart)
              .navigationBarsPadding()
              .padding(bottom = 12.dp),
        ) {
          BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            val containerWidth = maxWidth
            val density = LocalDensity.current
            var measuredWidthDp by remember { mutableStateOf(220.dp) }
            val isDualPaneActive = isDualPaneFolderSelected && selectedTab == MainTab.HOME
            val isMiniPlayerActive = isMiniPlayerVisible && (isLandscape || isTablet)
            val isCustomAligned = isDualPaneActive || isMiniPlayerActive

            val animatedWidthDp by animateDpAsState(
              targetValue = measuredWidthDp,
              animationSpec =
                spring(
                  dampingRatio = Spring.DampingRatioNoBouncy,
                  stiffness = Spring.StiffnessMedium,
                ),
              label = "measured_width_anim",
            )

            val targetLeftPadding =
              when {
                isDualPaneActive ->
                  ((containerWidth * 0.20f) - (animatedWidthDp / 2)).coerceAtLeast(16.dp)
                isMiniPlayerActive ->
                  16.dp
                else ->
                  ((containerWidth - animatedWidthDp) / 2).coerceAtLeast(16.dp)
              }

            val animatedLeftPadding by animateDpAsState(
              targetValue = targetLeftPadding,
              animationSpec =
                spring(
                  dampingRatio = Spring.DampingRatioNoBouncy,
                  stiffness = Spring.StiffnessMedium,
                ),
              label = "pill_left_padding",
            )

            SideEffect {
              val targetLeft = if (isCustomAligned) animatedLeftPadding else ((containerWidth - animatedWidthDp) / 2).coerceAtLeast(16.dp)
              if (NavigationBarState.navbarLeftOffset != targetLeft) {
                NavigationBarState.navbarLeftOffset = targetLeft
              }
              if (NavigationBarState.navbarWidth != animatedWidthDp) {
                NavigationBarState.navbarWidth = animatedWidthDp
              }
            }

            Box(
              modifier =
                Modifier
                  .fillMaxWidth()
                  .then(
                    if (isCustomAligned) {
                      Modifier
                        .wrapContentSize(Alignment.TopStart)
                        .padding(start = animatedLeftPadding)
                    } else {
                      Modifier.wrapContentSize(Alignment.TopCenter)
                    }
                  ),
            ) {
                ExpressivePillNavigationBar(
                  visibleTabs = visibleTabs,
                  selectedTab = selectedTab,
                  onTabSelected = onTabSelected,
                  pagerState = pagerState,
                  maxWidth = (containerWidth - 32.dp).coerceAtLeast(180.dp),
                  modifier =
                  Modifier.onGloballyPositioned { coords ->
                    val w = with(density) { coords.size.width.toDp() }
                    if (w > 0.dp && w != measuredWidthDp) {
                      measuredWidthDp = w
                    }
                  },
              )
            }
          }
        }
        },
      )
      }
    } // BrowserGlassSceneHost
  }
}

@Composable
private fun ExpressivePillNavigationBar(
  visibleTabs: List<MainScreen.MainTab>,
  selectedTab: MainScreen.MainTab,
  onTabSelected: (MainScreen.MainTab) -> Unit,
  modifier: Modifier = Modifier,
  pagerState: PagerState? = null,
  maxWidth: androidx.compose.ui.unit.Dp? = null,
) {
  val haptics = LocalHapticFeedback.current
  val appearancePreferences = koinInject<AppearancePreferences>()
  val liquidGlassSurfaces by appearancePreferences.liquidGlassSurfaces.collectAsState()
  val glassOpacity by appearancePreferences.glassSurfaceOpacity.collectAsState()
  val glassHighlight by appearancePreferences.glassSurfaceHighlight.collectAsState()

  val position =
    if (pagerState != null && visibleTabs.isNotEmpty()) {
      (pagerState.currentPage + pagerState.currentPageOffsetFraction).coerceIn(
        0f,
        (visibleTabs.size - 1).toFloat(),
      )
    } else {
      visibleTabs.indexOf(selectedTab).coerceAtLeast(0).toFloat()
    }

  fun activeTabWidth(tab: MainScreen.MainTab): androidx.compose.ui.unit.Dp =
    when (tab) {
      MainScreen.MainTab.HOME -> 92.dp
      MainScreen.MainTab.MUSIC -> 92.dp
      MainScreen.MainTab.RECENTS -> 104.dp
      MainScreen.MainTab.PLAYLISTS -> 108.dp
      MainScreen.MainTab.NETWORK -> 106.dp
      MainScreen.MainTab.JELLYFIN -> 120.dp
      MainScreen.MainTab.NAVIDROME -> 108.dp
      MainScreen.MainTab.AUDIOBOOKS -> 144.dp
      MainScreen.MainTab.PROFILE -> 100.dp
    }

  val inactiveTabWidth = 44.dp
  val spacing = 4.dp
  val startPadding = 6.dp

  // While the pill is dragged the hovered tab opens like it does during a pager swipe, so its
  // label has room. The gesture itself maps the finger against centres frozen at drag start.
  var dragPosition by remember { mutableStateOf<Float?>(null) }
  val glassTuning = app.infinity.mpvz.ui.theme.LocalGlassCustomization.current
  val glassMotion = glassTuning.motion
  val telegramFastGlass = liquidGlassSurfaces && glassTuning.frostedFast
  val darkTheme = MaterialTheme.colorScheme.surface.luminance() < 0.5f
  val motionAllowed = liquidGlassSurfaces && rememberBrowserGlassMotionAllowed()
  val fingerDragging = pagerState?.interactionSource?.collectIsDraggedAsState()?.value == true
  val lastIndex = (visibleTabs.size - 1).coerceAtLeast(0)
  val targetIndex = visibleTabs.indexOf(selectedTab).coerceAtLeast(0).toFloat()
  // A single finite spring owns the visual lens. Pager drags follow the finger without lag;
  // programmatic tab changes keep a separate spring trajectory instead of snapping each frame.
  val lensPosition = remember { Animatable(position) }
  val layoutPosition = dragPosition ?: position
  val tabWidths = remember(layoutPosition, visibleTabs) {
    visibleTabs.mapIndexed { index, tab ->
      val fraction = (1f - kotlin.math.abs(layoutPosition - index)).coerceIn(0f, 1f)
      androidx.compose.ui.unit.lerp(inactiveTabWidth, activeTabWidth(tab), fraction)
    }
  }
  val tabOffsets = remember(tabWidths) {
    var acc = startPadding
    tabWidths.map { w ->
      val left = acc
      acc += w + spacing
      left
    }
  }

  LaunchedEffect(targetIndex, fingerDragging, if (fingerDragging) position else 0f, motionAllowed, glassMotion) {
    when {
      !motionAllowed -> lensPosition.snapTo(targetIndex)
      fingerDragging -> lensPosition.snapTo(position)
      telegramFastGlass -> lensPosition.animateTo(
        targetIndex,
        spring(
          stiffness = 520f,
          dampingRatio = (0.78f - 0.08f * (glassMotion - 1f).coerceIn(-0.5f, 1f)).coerceIn(0.66f, 0.92f),
        ),
      )
      else -> lensPosition.animateTo(targetIndex, spring(stiffness = 440f, dampingRatio = 1f - 0.26f * glassMotion))
    }
  }
  var hoveredTab by remember { mutableIntStateOf(targetIndex.toInt().coerceIn(0, lastIndex)) }
  LaunchedEffect(targetIndex, lastIndex) {
    hoveredTab = targetIndex.toInt().coerceIn(0, lastIndex)
  }
  val visualPosition = (dragPosition ?: if (!motionAllowed || fingerDragging) position else lensPosition.value)
    .coerceIn(0f, lastIndex.toFloat())
  val visualFloor = visualPosition.toInt().coerceIn(0, lastIndex)
  val visualCeil = (visualFloor + 1).coerceAtMost(lastIndex)
  val visualFraction = (visualPosition - visualFloor).coerceIn(0f, 1f)
  val lensBaseLeft = if (tabOffsets.isEmpty()) startPadding else
    androidx.compose.ui.unit.lerp(tabOffsets[visualFloor], tabOffsets[visualCeil], visualFraction)
  val lensBaseWidth = if (tabWidths.isEmpty()) inactiveTabWidth else
    androidx.compose.ui.unit.lerp(tabWidths[visualFloor], tabWidths[visualCeil], visualFraction)
  val direction = NavigationGlassMotionPolicy.clampDirection(
    if (fingerDragging) position - (pagerState?.settledPage ?: 0) else targetIndex - lensPosition.value,
  )
  val density = LocalDensity.current
  val isRtl = LocalLayoutDirection.current == androidx.compose.ui.unit.LayoutDirection.Rtl
  val tabCentersPx = remember(tabOffsets, tabWidths, density) {
    tabOffsets.mapIndexed { index, left -> with(density) { (left + tabWidths[index] / 2).toPx() } }
  }
// Read, not keyed: tab centres move while the hovered tab opens, and restarting the
  // pointerInput on every width change would cancel the drag mid-gesture.
  val latestTabCenters by rememberUpdatedState(tabCentersPx)
  val latestVisibleTabs by rememberUpdatedState(visibleTabs)
  val latestOnTabSelected by rememberUpdatedState(onTabSelected)
  val pillScroll = rememberScrollState()
  val dragModifier = Modifier.navPillDragGesture(
    tabCount = visibleTabs.size,
    selectedIndex = targetIndex.toInt(),
    isRtl = isRtl,
    tabCenters = { latestTabCenters },
    scrollState = pillScroll,
    onDragPosition = { dragPosition = it },
    onHoverChanged = { index ->
      if (index != hoveredTab && dragPosition != null) haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
      hoveredTab = index
    },
    onRelease = { target, _ -> latestVisibleTabs.getOrNull(target)?.let(latestOnTabSelected) },
  )
  val lensGeometry = with(density) {
    if (motionAllowed) NavigationGlassMotionPolicy.dragGeometry(
      lensBaseLeft.toPx(), lensBaseWidth.toPx(), visualFraction, direction, glassMotion,
    ) else NavigationGlassMotionPolicy.settledGeometry(lensBaseLeft.toPx(), lensBaseWidth.toPx())
  }
  BrowserGlassSurface(
    enabled = liquidGlassSurfaces,
    opacity = glassOpacity,
    highlight = glassHighlight,
    cornerRadius = 1000.dp,
    selected = false,
    modifier = modifier
      .then(if (maxWidth != null) Modifier.widthIn(max = maxWidth) else Modifier),
  ) {
    Box(
      modifier =
        Modifier
            .wrapContentWidth()
            .then(dragModifier)
            .horizontalScroll(pillScroll)
            .clipToBounds()
          .padding(horizontal = startPadding, vertical = 6.dp),
    ) {
      // In Telegram fast-glass mode, render the sliding droplet as a single zero-layer-record
      // specular liquid pill over the outer refracted capsule (no nested GraphicsLayer/shader).
      if (telegramFastGlass) {
        val dragBulge by animateFloatAsState(
          targetValue = if (dragPosition != null && motionAllowed) 1.055f else 1f,
          animationSpec = spring(stiffness = 580f, dampingRatio = 0.72f),
          label = "nav_droplet_bulge",
        )
        val deformMag = kotlin.math.abs(lensGeometry.deformation).coerceIn(0f, 1f)
        val accentTint = CleanFrostedGlassPolicy.vibrantAccent(MaterialTheme.colorScheme.primary, darkTheme)
        val dropletFillTop = if (darkTheme) Color.White.copy(alpha = 0.16f) else Color.White.copy(alpha = 0.72f)
        val dropletFillBottom = if (darkTheme) accentTint.copy(alpha = 0.18f) else accentTint.copy(alpha = 0.12f)
        val dropletRimTop = Color.White.copy(alpha = if (darkTheme) 0.34f else 0.90f)
        val dropletRimBottom = Color.White.copy(alpha = if (darkTheme) 0.08f else 0.30f)
        Box(
          modifier = Modifier
            .offset(x = with(density) { lensGeometry.left.toDp() } - startPadding, y = 0.dp)
            .width(with(density) { lensGeometry.width.toDp() })
            .height(44.dp)
            .graphicsLayer {
              scaleX = dragBulge + 0.045f * deformMag
              scaleY = dragBulge - 0.025f * deformMag
            }
            .drawWithCache {
              val corner = CornerRadius(size.height / 2f)
              val fillBrush = Brush.verticalGradient(listOf(dropletFillTop, dropletFillBottom))
              val rimBrush = Brush.verticalGradient(listOf(dropletRimTop, Color.Transparent, dropletRimBottom))
              val rimStroke = Stroke(0.75.dp.toPx())
              onDrawBehind {
                drawRoundRect(fillBrush, cornerRadius = corner)
                drawRoundRect(rimBrush, cornerRadius = corner, style = rimStroke)
              }
            },
        )
      } else {
        // Legacy multi-layer glass path when Frosted (Fast) is turned off.
        BrowserGlassSurface(
          enabled = liquidGlassSurfaces,
          opacity = glassOpacity,
          highlight = glassHighlight,
          cornerRadius = 1000.dp,
          selected = true,
          deformation = kotlin.math.abs(lensGeometry.deformation),
          modifier = Modifier
            .offset(x = with(density) { lensGeometry.left.toDp() } - startPadding, y = 0.dp)
            .width(with(density) { lensGeometry.width.toDp() })
            .height(44.dp),
        ) {}
      }

      // Tab buttons row positioned directly on top of the track
      Row(
        horizontalArrangement = Arrangement.spacedBy(spacing, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        visibleTabs.forEachIndexed { index, tab ->
          val tabFraction = if (dragPosition != null) {
            (1f - kotlin.math.abs(visualPosition - index)).coerceIn(0f, 1f)
          } else {
            (1f - kotlin.math.abs(position - index)).coerceIn(0f, 1f)
          }
          val tabWidth = tabWidths.getOrElse(index) { inactiveTabWidth }

          val selectedContentColor =
            if (liquidGlassSurfaces) MaterialTheme.colorScheme.onSurface
            else MaterialTheme.colorScheme.onPrimaryContainer
          val contentColor =
            androidx.compose.ui.graphics.lerp(
              MaterialTheme.colorScheme.onSurfaceVariant,
              selectedContentColor,
              tabFraction,
            )

          val tabInteraction = remember { MutableInteractionSource() }
          val tabPressed by tabInteraction.collectIsPressedAsState()
          val tabPressScale by animateFloatAsState(
            targetValue = if (tabPressed && motionAllowed) 0.92f else 1f,
            animationSpec = spring(stiffness = 700f, dampingRatio = 0.65f),
            label = "nav_tab_press_scale",
          )
          Box(
            modifier =
            Modifier
                .width(tabWidth)
                .height(44.dp)
                .graphicsLayer {
                  scaleX = tabPressScale
                  scaleY = tabPressScale
                }
                .clip(CircleShape)
                .semantics {
                  role = Role.Tab
                  selected = if (dragPosition != null) hoveredTab == index else index == targetIndex.toInt()
                }
                .clickable(
                  interactionSource = tabInteraction,
                  indication = if (telegramFastGlass && motionAllowed) null else androidx.compose.material3.ripple(bounded = true),
                ) {
                  haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                  onTabSelected(tab)
                },
            contentAlignment = Alignment.Center,
          ) {
            Row(
              modifier = Modifier.padding(horizontal = 8.dp),
              horizontalArrangement = Arrangement.Center,
              verticalAlignment = Alignment.CenterVertically,
            ) {
              when (tab) {
                MainScreen.MainTab.HOME ->
                  Icon(
                    Icons.RoundedFilled.Home,
                    contentDescription = stringResource(R.string.ui_home),
                    tint = contentColor,
                    modifier = Modifier.size(22.dp),
                  )
                MainScreen.MainTab.MUSIC ->
                  Icon(
                    Icons.RoundedFilled.Audiotrack,
                    contentDescription = stringResource(R.string.ui_music),
                    tint = contentColor,
                    modifier = Modifier.size(22.dp),
                  )
                MainScreen.MainTab.RECENTS ->
                  Icon(
                    Icons.RoundedFilled.History,
                    contentDescription = stringResource(R.string.ui_recents),
                    tint = contentColor,
                    modifier = Modifier.size(22.dp),
                  )
                MainScreen.MainTab.PLAYLISTS ->
                  Icon(
                    Icons.RoundedFilled.PlaylistPlay,
                    contentDescription = stringResource(R.string.ui_playlists),
                    tint = contentColor,
                    modifier = Modifier.size(22.dp),
                  )
                MainScreen.MainTab.NETWORK ->
                  Icon(
                    Icons.RoundedFilled.BringYourOwnIp,
                    contentDescription = stringResource(R.string.ui_network),
                    tint = contentColor,
                    modifier = Modifier.size(22.dp),
                  )
                MainScreen.MainTab.JELLYFIN ->
                  androidx.compose.material3.Icon(
                    painter = painterResource(R.drawable.ic_jellyfin),
                    contentDescription = "Jellyfin",
                    tint = contentColor,
                    modifier = Modifier.size(22.dp),
                  )
                MainScreen.MainTab.NAVIDROME ->
                  androidx.compose.material3.Icon(
                    painter = painterResource(R.drawable.ic_navidrome),
                    contentDescription = stringResource(R.string.pref_navidrome_title),
                    tint = contentColor,
                    modifier = Modifier.size(22.dp),
                  )
                MainScreen.MainTab.AUDIOBOOKS ->
                  Icon(
                    Icons.RoundedFilled.AudiobookWave,
                    contentDescription = stringResource(R.string.audiobooks_title),
                    tint = contentColor,
                    modifier = Modifier.size(24.dp),
                  )
                MainScreen.MainTab.PROFILE ->
                  Icon(
                    Icons.RoundedFilled.Person,
                    contentDescription = stringResource(R.string.ui_profile),
                    tint = contentColor,
                    modifier = Modifier.size(24.dp),
                  )
              }

              if (tabFraction > 0.05f) {
                Spacer(modifier = Modifier.width(androidx.compose.ui.unit.lerp(0.dp, 6.dp, tabFraction)))
                Text(
                  text =
                    when (tab) {
                      MainScreen.MainTab.HOME -> stringResource(R.string.ui_home)
                      MainScreen.MainTab.MUSIC -> stringResource(R.string.ui_music)
                      MainScreen.MainTab.RECENTS -> stringResource(R.string.ui_recents)
                      MainScreen.MainTab.PLAYLISTS -> stringResource(R.string.ui_playlists)
                      MainScreen.MainTab.NETWORK -> stringResource(R.string.ui_network)
                      MainScreen.MainTab.JELLYFIN -> stringResource(R.string.ui_jellyfin)
                      MainScreen.MainTab.NAVIDROME -> stringResource(R.string.pref_navidrome_title)
                      MainScreen.MainTab.AUDIOBOOKS -> stringResource(R.string.audiobooks_title)
                      MainScreen.MainTab.PROFILE -> stringResource(R.string.ui_profile)
                    },
                  style = MaterialTheme.typography.labelMedium,
                  fontWeight = FontWeight.Bold,
                  color = contentColor,
                  maxLines = 1,
                  softWrap = false,
                  overflow = TextOverflow.Clip,
                  modifier =
                    Modifier.graphicsLayer {
                      alpha = ((tabFraction - 0.25f) / 0.75f).coerceIn(0f, 1f)
                    },
                )
              }
            }
          }
        }
      }
    }
  }
}

val LocalNavigationBarHeight = compositionLocalOf { 0.dp }

// True for a screen hosted as a bottom-navigation page; false when the same screen is pushed on the back stack.
val LocalIsMainTabPage = compositionLocalOf { false }

// CompositionLocal for main navigation bar
val LocalMainNavigationBar =
  compositionLocalOf<@Composable (Modifier) -> Unit> {
    { }
  }
