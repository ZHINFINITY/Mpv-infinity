/* Copyright (c) 2026 ZHINFINITY. See LICENSE for project-specific terms. */
package app.infinity.mpvz.ui.player

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

class Media3FlowOutputSurfaceReleaseContractTest {
  private fun sinkSource(): String {
    val root = generateSequence(File(requireNotNull(System.getProperty("user.dir")))) { it.parentFile }
      .first { File(it, "app/src/main/java/app/infinity/mpvz").isDirectory }
    return File(root, "app/src/main/java/app/infinity/mpvz/ui/player/Media3FlowVideoSink.kt").readText()
  }

  @Test fun clearWaitsForPresentationThreadSurfaceReleaseFence() {
    val source = sinkSource()
    val clear = source.substringAfter("override fun clearOutputSurfaceInfo()")
      .substringBefore("override fun setChangeFrameRateStrategy")

    assertTrue(clear.contains("val releaseFence = CountDownLatch(1)"))
    assertTrue(clear.contains("destroyWindowSurface { releaseFence.countDown() }"))
    assertTrue(clear.contains("releaseFence.await(GL_INIT_TIMEOUT_MS, TimeUnit.MILLISECONDS)"))
    assertTrue(clear.indexOf("releaseFence.await") > clear.indexOf("val posted = try"))
    assertTrue(clear.contains("event=output_surface_release state=complete"))
    assertTrue(clear.contains("val failureState = if (completed) \"release_failed\" else \"timeout\""))
    assertTrue(clear.contains("event=output_surface_release state=\$failureState"))
  }

  @Test fun releaseFenceCompletesOnlyAfterPresentationDrainAndEglDestroy() {
    val destroy = sinkSource()
      .substringAfter("private fun destroyWindowSurface(onDestroyed")
      .substringBefore("private fun drawPresentationFullscreenTriangle()")
    val eglDestroy = destroy.indexOf("EGL14.eglDestroySurface(eglDisplay, windowSurface)")
    val completed = destroy.indexOf("onDestroyed?.invoke()", eglDestroy)

    assertTrue(destroy.contains("presentationQueue.hasPresenting()"))
    assertTrue(destroy.contains("destroyWindowSurfaceOnPresentationThread(onDestroyed)"))
    val noWindowSurface = destroy.indexOf("if (windowSurface == EGL14.EGL_NO_SURFACE)")
    val pbuffer = destroy.indexOf("makePresentationPbufferCurrent()")
    assertTrue(noWindowSurface >= 0)
    assertTrue(noWindowSurface < pbuffer)
    assertTrue(destroy.substring(noWindowSurface, pbuffer).contains("onDestroyed?.invoke()"))
    assertTrue(eglDestroy >= 0)
    assertTrue(completed > eglDestroy)
  }

  @Test fun presentationContextDestructionWaitsForPresentingSlotToDrain() {
    val destroy = sinkSource()
      .substringAfter("private fun destroyPresentationContextOnThread()")
      .substringBefore("private fun createWindowSurface()")
    val guard = destroy.indexOf("if (presentationQueue.hasPresenting())")
    assertTrue(guard >= 0)

    val retry = destroy.indexOf("presentationHandler.postDelayed", guard)
    assertTrue(retry > guard)
    assertTrue(destroy.contains("PRESENTATION_FENCE_POLL_DELAY_MS"))

    val returnFromGuard = destroy.indexOf("return", retry)
    val destroyWindow = destroy.indexOf("destroyWindowSurfaceOnPresentationThread()")
    val deleteProgram = destroy.indexOf("GLES20.glDeleteProgram")
    val destroyContext = destroy.indexOf("EGL14.eglDestroyContext")
    assertTrue(returnFromGuard > retry)
    assertTrue(destroyWindow > returnFromGuard)
    assertTrue(deleteProgram > returnFromGuard)
    assertTrue(destroyContext > returnFromGuard)
  }

  @Test fun disabledFlowRendererReleasesEglSurfaceAndBlocksReclaim() {
    val root = generateSequence(File(requireNotNull(System.getProperty("user.dir")))) { it.parentFile }
      .first { File(it, "app/src/main/java/app/infinity/mpvz").isDirectory }
    val renderers = File(
      root,
      "app/src/main/java/app/infinity/mpvz/ui/player/Media3FlowRenderersFactory.java",
    ).readText()
    assertTrue(renderers.contains("protected void onEnabled("))
    assertTrue(renderers.contains("flowSink.onRendererEnabled();"))
    assertTrue(renderers.contains("protected void onDisabled()"))
    assertTrue(renderers.contains("protected void onReset()"))
    assertTrue(renderers.contains("flowSink.onRendererDisabled();"))

    val sink = sinkSource()
    val onDisabled = sink.substringAfter("fun onRendererDisabled()")
      .substringBefore("override fun onInputStreamChanged")
    assertTrue(onDisabled.contains("rendererActive = false"))
    assertTrue(onDisabled.contains("val releaseFence = CountDownLatch(1)"))
    assertTrue(onDisabled.contains("destroyWindowSurface { releaseFence.countDown() }"))
    assertTrue(onDisabled.contains("releaseFence.await(GL_INIT_TIMEOUT_MS, TimeUnit.MILLISECONDS)"))
    assertTrue(sink.contains("rendererActive = rendererActive"))
    assertTrue(
      sink.contains("fun isPreflightAvailable(): Boolean = preflightAvailable && !disposed && !outputSurfaceReleaseFailed"),
    )
    assertTrue(onDisabled.contains("hasActiveWindowSurface || pendingWindowSurfaceCreations > 0"))
    assertTrue(onDisabled.contains("if (disposed || outputSurfaceReleaseFailed || !needsSurfaceRelease) return"))
    val failureStateMarker = "val failureState = if (completed) \"release_failed\" else \"timeout\""
    assertTrue(onDisabled.contains(failureStateMarker))
    val failureBranch = onDisabled.substringAfter(failureStateMarker)
    assertTrue(
      failureBranch.contains(
        "reportError(IllegalStateException(\"Media3 Flow failed to release output surface on renderer disable (\$failureState)\"))",
      ),
    )
  }
}
