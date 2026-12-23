/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code. See LICENSE for terms.
 */
package app.infinity.mpvz.ui.theme

import android.graphics.BitmapShader
import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.graphics.Shader
import androidx.annotation.RequiresApi
import androidx.compose.ui.graphics.asComposeRenderEffect

/**
 * All [RuntimeShader] construction lives in this API 33 class.
 *
 * ART resolves classes referenced by a method's constant pool when that method first
 * runs. Keeping RuntimeShader out of [BrowserGlassScene] and [LiquidGlassBackdrop]
 * prevents a `NoClassDefFoundError` on Android 10 (Xiaomi Redmi 8, API 29).
 */
@RequiresApi(33)
internal object AgslRuntimeShaders {
  fun glassOptics(): RuntimeShader? =
    GlassShaderCache.shared(GLASS_OPTICS) { RuntimeShader(GLASS_OPTICS) }

  fun browserLens(): RuntimeShader? =
    runCatching { RuntimeShader(BROWSER_LENS) }.getOrNull()

  private fun betterPlayerOptics(): RuntimeShader? =
    GlassShaderCache.shared(BetterGlassProfile.PLAYER_SNELL_SHADER) {
      RuntimeShader(BetterGlassProfile.PLAYER_SNELL_SHADER)
    }

  private val betterBrowserLensCache = java.util.WeakHashMap<RuntimeShader, RuntimeShader>()

  private fun betterBrowserLens(): RuntimeShader? =
    runCatching { RuntimeShader(BetterGlassProfile.BROWSER_SNELL_SHADER) }.getOrNull()

  private fun fastRefractShader(): RuntimeShader? =
    runCatching { RuntimeShader(CleanFrostedGlassPolicy.TELEGRAM_FAST_REFRACT_SHADER) }.getOrNull()

  private fun betterBrowserLensFor(owner: RuntimeShader): RuntimeShader? =
    synchronized(betterBrowserLensCache) {
      betterBrowserLensCache[owner]
        ?: betterBrowserLens()?.also { betterBrowserLensCache[owner] = it }
    }

  fun browserLensEffect(
    shader: Any?,
    paneWidth: Float,
    paneHeight: Float,
    radius: Float,
    bend: Float,
    motion: Float,
    frostPx: Float,
  ): androidx.compose.ui.graphics.RenderEffect? = runCatching {
    // Any driver/uniform failure falls back to the frosted pane instead of crashing the draw.
    val runtimeShader = shader as? RuntimeShader ?: return@runCatching null
    browserLensEffectUnchecked(runtimeShader, paneWidth, paneHeight, radius, bend, motion, frostPx)
  }.getOrNull()

  private fun browserLensEffectUnchecked(
    shader: RuntimeShader,
    paneWidth: Float,
    paneHeight: Float,
    radius: Float,
    bend: Float,
    motion: Float,
    frostPx: Float,
  ): androidx.compose.ui.graphics.RenderEffect? {
    if (BetterGlassProfile.active) {
      val betterShader = betterBrowserLensFor(shader)
      if (betterShader != null) {
        val density = BetterGlassProfile.density
        betterShader.setFloatUniform("pane", paneWidth, paneHeight)
        betterShader.setFloatUniform("radius", radius)
        betterShader.setFloatUniform("thickness", BetterGlassProfile.thicknessPx(paneWidth, paneHeight, density))
        betterShader.setFloatUniform("ior", BetterGlassProfile.REFRACTIVE_INDEX)
        betterShader.setFloatUniform("intensity", BetterGlassProfile.browserIntensity(bend, density, motion))
        return createBrowserLensComposeEffect(betterShader, frostPx)
      }
    }
    shader.setFloatUniform("pane", paneWidth, paneHeight)
    shader.setFloatUniform("radius", radius)
    shader.setFloatUniform("bend", bend)
    shader.setFloatUniform("motion", motion)
    return createBrowserLensComposeEffect(shader, frostPx)
  }

  private fun createBrowserLensComposeEffect(
    shader: RuntimeShader,
    frostPx: Float,
  ): androidx.compose.ui.graphics.RenderEffect {
    val lensEffect = RenderEffect.createRuntimeShaderEffect(shader, "scene")
    val chained =
      if (frostPx > 0f) {
        RenderEffect.createChainEffect(
          lensEffect,
          RenderEffect.createBlurEffect(frostPx, frostPx, Shader.TileMode.CLAMP),
        )
      } else {
        lensEffect
      }
    return chained.asComposeRenderEffect()
  }

  fun browserLensHandle(
    paneWidth: Float,
    paneHeight: Float,
    radius: Float,
    bend: Float,
    frostPx: Float,
  ): BrowserLensEffectHandle? = runCatching {
    if (BetterGlassProfile.active) {
      betterBrowserLensHandle(paneWidth, paneHeight, radius, bend, frostPx)?.let { return@runCatching it }
    }
    val shader = browserLens() ?: return@runCatching null
    shader.setFloatUniform("pane", paneWidth, paneHeight)
    shader.setFloatUniform("radius", radius)
    shader.setFloatUniform("bend", bend)
    shader.setFloatUniform("motion", 0f)
    val initialEffect = createBrowserLensComposeEffect(shader, frostPx)
    BrowserLensEffectHandle(initialEffect) { motion ->
      runCatching {
        shader.setFloatUniform("motion", motion.coerceIn(0f, 1f))
        createBrowserLensComposeEffect(shader, frostPx)
      }.getOrNull()
    }
  }.getOrNull()

  fun bindGlassOptics(
    shader: Any,
    sourceShader: BitmapShader,
    paint: android.graphics.Paint,
    paneWidth: Float,
    paneHeight: Float,
    originX: Float,
    originY: Float,
    sceneLeft: Float,
    sceneTop: Float,
    sceneWidth: Float,
    sceneHeight: Float,
    imageWidth: Float,
    imageHeight: Float,
    radius: Float,
    bevel: Float,
    lightX: Float,
    lightY: Float,
    specular: Float,
    fresnel: Float,
    strength: Float,
  ): Boolean =
    runCatching {
      if (BetterGlassProfile.active) {
        val betterRuntime = betterPlayerOptics()
        if (betterRuntime != null) {
          val density = BetterGlassProfile.density
          sourceShader.setLocalMatrix(null)
          betterRuntime.setInputShader("scene", sourceShader)
          betterRuntime.setFloatUniform("pane", paneWidth, paneHeight)
          betterRuntime.setFloatUniform("origin", originX, originY)
          betterRuntime.setFloatUniform("sceneOrigin", sceneLeft, sceneTop)
          betterRuntime.setFloatUniform("sceneSize", sceneWidth, sceneHeight)
          betterRuntime.setFloatUniform("imageSize", imageWidth, imageHeight)
          betterRuntime.setFloatUniform("radius", radius)
          betterRuntime.setFloatUniform("thickness", BetterGlassProfile.thicknessPx(paneWidth, paneHeight, density))
          betterRuntime.setFloatUniform("ior", BetterGlassProfile.REFRACTIVE_INDEX)
          betterRuntime.setFloatUniform("intensity", BetterGlassProfile.playerIntensity(strength, density))
          paint.shader = betterRuntime
          return@runCatching
        }
      }
      val runtime = shader as RuntimeShader
      sourceShader.setLocalMatrix(null)
      runtime.setInputShader("scene", sourceShader)
      runtime.setFloatUniform("pane", paneWidth, paneHeight)
      runtime.setFloatUniform("origin", originX, originY)
      runtime.setFloatUniform("sceneOrigin", sceneLeft, sceneTop)
      runtime.setFloatUniform("sceneSize", sceneWidth, sceneHeight)
      runtime.setFloatUniform("imageSize", imageWidth, imageHeight)
      runtime.setFloatUniform("radius", radius)
      runtime.setFloatUniform("bevel", bevel)
      runtime.setFloatUniform("light", lightX, lightY)
      runtime.setFloatUniform("specular", specular)
      runtime.setFloatUniform("fresnel", fresnel)
      runtime.setFloatUniform("strength", strength)
      paint.shader = runtime
    }.isSuccess

  /**
   * Single-pass Telegram-style AGSL edge refraction over an already-blurred 0.25x backdrop.
   * Intentionally chains zero extra blur passes so GPU fill-rate stays minimal.
   */
  fun fastRefractHandle(
    paneWidth: Float,
    paneHeight: Float,
    radius: Float,
    density: Float,
    refractionStrength: Float,
  ): BrowserLensEffectHandle? = runCatching {
    if (paneWidth < 1f || paneHeight < 1f) return@runCatching null
    val initialIntensity = CleanFrostedGlassPolicy.fastRefractionIntensity(refractionStrength, 0f)
    if (initialIntensity <= 0.001f) return@runCatching null
    val shader = fastRefractShader() ?: return@runCatching null
    val thickness = CleanFrostedGlassPolicy.fastRefractionThicknessPx(paneWidth, paneHeight, density)
    shader.setFloatUniform("pane", paneWidth, paneHeight)
    shader.setFloatUniform("radius", radius)
    shader.setFloatUniform("thickness", thickness)
    shader.setFloatUniform("ior", CleanFrostedGlassPolicy.FastRefractionIor)
    shader.setFloatUniform("intensity", initialIntensity)
    val initialEffect = RenderEffect.createRuntimeShaderEffect(shader, "scene").asComposeRenderEffect()
    BrowserLensEffectHandle(initialEffect) { motion ->
      runCatching {
        shader.setFloatUniform(
          "intensity",
          CleanFrostedGlassPolicy.fastRefractionIntensity(refractionStrength, motion),
        )
        RenderEffect.createRuntimeShaderEffect(shader, "scene").asComposeRenderEffect()
      }.getOrNull()
    }
  }.getOrNull()

  fun bindFastPlayerRefract(
    sourceShader: BitmapShader,
    paint: android.graphics.Paint,
    paneWidth: Float,
    paneHeight: Float,
    originX: Float,
    originY: Float,
    sceneLeft: Float,
    sceneTop: Float,
    sceneWidth: Float,
    sceneHeight: Float,
    imageWidth: Float,
    imageHeight: Float,
    radius: Float,
    density: Float,
    refractionStrength: Float,
  ): Boolean = runCatching {
    val intensity = CleanFrostedGlassPolicy.fastRefractionIntensity(refractionStrength, 0f)
    if (intensity <= 0.001f) return@runCatching false
    val runtime = betterPlayerOptics() ?: return@runCatching false
    sourceShader.setLocalMatrix(null)
    runtime.setInputShader("scene", sourceShader)
    runtime.setFloatUniform("pane", paneWidth, paneHeight)
    runtime.setFloatUniform("origin", originX, originY)
    runtime.setFloatUniform("sceneOrigin", sceneLeft, sceneTop)
    runtime.setFloatUniform("sceneSize", sceneWidth, sceneHeight)
    runtime.setFloatUniform("imageSize", imageWidth, imageHeight)
    runtime.setFloatUniform("radius", radius)
    runtime.setFloatUniform(
      "thickness",
      CleanFrostedGlassPolicy.fastRefractionThicknessPx(paneWidth, paneHeight, density),
    )
    runtime.setFloatUniform("ior", CleanFrostedGlassPolicy.FastRefractionIor)
    runtime.setFloatUniform("intensity", intensity)
    paint.shader = runtime
    true
  }.getOrDefault(false)

  private fun betterBrowserLensHandle(
    paneWidth: Float,
    paneHeight: Float,
    radius: Float,
    bend: Float,
    frostPx: Float,
  ): BrowserLensEffectHandle? {
    val betterShader = betterBrowserLens() ?: return null
    val density = BetterGlassProfile.density
    betterShader.setFloatUniform("pane", paneWidth, paneHeight)
    betterShader.setFloatUniform("radius", radius)
    betterShader.setFloatUniform("thickness", BetterGlassProfile.thicknessPx(paneWidth, paneHeight, density))
    betterShader.setFloatUniform("ior", BetterGlassProfile.REFRACTIVE_INDEX)
    betterShader.setFloatUniform("intensity", BetterGlassProfile.browserIntensity(bend, density, 0f))
    val betterInitialEffect = createBrowserLensComposeEffect(betterShader, frostPx)
    return BrowserLensEffectHandle(betterInitialEffect) { motion ->
      runCatching {
        betterShader.setFloatUniform("intensity", BetterGlassProfile.browserIntensity(bend, density, motion))
        createBrowserLensComposeEffect(betterShader, frostPx)
      }.getOrNull()
    }
  }
}
