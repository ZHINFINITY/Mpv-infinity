package app.infinity.mpvz.ui.player

import android.content.Context
import android.opengl.GLES20 as GL
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Run all three passes on the presenting GL context, using the same texture throughout.
 * Only the two-texel tracker state survives between frames. No readback to the CPU.
 */
internal class DynamicCropRenderer(context: Context) {
  private val programs = IntArray(3)
  private val tex = IntArray(3)
  private val fbo = IntArray(3)
  private val quad = IntArray(1)

  init {
    try {
      val vertex = """
        attribute vec2 position;
        varying highp vec2 uv0;
        void main() {
            uv0 = position * 0.5 + 0.5;
            gl_Position = vec4(position, 0.0, 1.0);
        }
      """.trimIndent()
      listOf("rows", "track", "fit").forEachIndexed { index, stage ->
        val body = context.assets.open("dynamic-crop/$stage.glsl").bufferedReader().use { it.readText() }
        val fragment = """
          precision highp float;
          varying highp vec2 uv0;
          uniform highp sampler2D image0;
          uniform highp sampler2D aux;
          uniform vec2 input_size;
          uniform vec2 target_size;
          $body
          void main() { gl_FragColor = hook(); }
        """.trimIndent()
        val program = GL.glCreateProgram()
        programs[index] = program
        attach(program, GL.GL_VERTEX_SHADER, vertex)
        attach(program, GL.GL_FRAGMENT_SHADER, fragment)
        GL.glBindAttribLocation(program, 0, "position")
        GL.glLinkProgram(program)
        val status = IntArray(1)
        GL.glGetProgramiv(program, GL.GL_LINK_STATUS, status, 0)
        check(status[0] != 0) { GL.glGetProgramInfoLog(program) }
        GL.glUseProgram(program)
        GL.glUniform1i(GL.glGetUniformLocation(program, "image0"), 0)
        GL.glUniform1i(GL.glGetUniformLocation(program, "aux"), 1)
      }
      val points = ByteBuffer.allocateDirect(24).order(ByteOrder.nativeOrder()).asFloatBuffer()
      points.put(floatArrayOf(-1f, -1f, 3f, -1f, -1f, 3f)).position(0)
      GL.glGenBuffers(1, quad, 0)
      GL.glBindBuffer(GL.GL_ARRAY_BUFFER, quad[0])
      GL.glBufferData(GL.GL_ARRAY_BUFFER, 24, points, GL.GL_STATIC_DRAW)
      GL.glBindBuffer(GL.GL_ARRAY_BUFFER, 0)
      GL.glGenTextures(tex.size, tex, 0)
      GL.glGenFramebuffers(fbo.size, fbo, 0)
      for (i in tex.indices) {
        GL.glBindTexture(GL.GL_TEXTURE_2D, tex[i])
        GL.glTexParameteri(GL.GL_TEXTURE_2D, GL.GL_TEXTURE_MIN_FILTER, GL.GL_NEAREST)
        GL.glTexParameteri(GL.GL_TEXTURE_2D, GL.GL_TEXTURE_MAG_FILTER, GL.GL_NEAREST)
        GL.glTexParameteri(GL.GL_TEXTURE_2D, GL.GL_TEXTURE_WRAP_S, GL.GL_CLAMP_TO_EDGE)
        GL.glTexParameteri(GL.GL_TEXTURE_2D, GL.GL_TEXTURE_WRAP_T, GL.GL_CLAMP_TO_EDGE)
        GL.glTexImage2D(GL.GL_TEXTURE_2D, 0, GL.GL_RGBA, if (i == 0) 1 else 2, if (i == 0) 512 else 1, 0, GL.GL_RGBA, GL.GL_UNSIGNED_BYTE, null)
        GL.glBindFramebuffer(GL.GL_FRAMEBUFFER, fbo[i])
        GL.glFramebufferTexture2D(GL.GL_FRAMEBUFFER, GL.GL_COLOR_ATTACHMENT0, GL.GL_TEXTURE_2D, tex[i], 0)
        check(GL.glCheckFramebufferStatus(GL.GL_FRAMEBUFFER) == GL.GL_FRAMEBUFFER_COMPLETE)
      }
    } catch (e: Exception) {
      release()
      throw e
    } finally {
      GL.glBindFramebuffer(GL.GL_FRAMEBUFFER, 0)
    }
  }

  private fun attach(program: Int, type: Int, source: String) {
    val shader = GL.glCreateShader(type)
    try {
      GL.glShaderSource(shader, source)
      GL.glCompileShader(shader)
      val status = IntArray(1)
      GL.glGetShaderiv(shader, GL.GL_COMPILE_STATUS, status, 0)
      check(status[0] != 0) { GL.glGetShaderInfoLog(shader) }
      GL.glAttachShader(program, shader)
    } finally {
      GL.glDeleteShader(shader)
    }
  }

  private val sourceLocation = GL.glGetUniformLocation(programs[2], "input_size")
  private val targetLocation = GL.glGetUniformLocation(programs[2], "target_size")

  private val historyLocation = GL.glGetUniformLocation(programs[1], "hasHistory")
  private var previous = 1
  private var lastStream = Long.MIN_VALUE
  private var lastRevision = Long.MIN_VALUE
  private var lastPts = Long.MIN_VALUE
  private var lastRatio = 0f

  fun draw(image: Int, ratio: Float, width: Int, height: Int, stream: Long, revision: Long, pts: Long) {
    val hasHistory = lastStream == stream && lastRevision == revision && lastRatio == ratio
    val next = 3 - previous
    // A redraw or duplicate presented by the display scheduler cannot prove a new format.
    val analyze = !hasHistory || lastPts != pts
    GL.glBindBuffer(GL.GL_ARRAY_BUFFER, quad[0])
    GL.glEnableVertexAttribArray(0)
    GL.glVertexAttribPointer(0, 2, GL.GL_FLOAT, false, 0, 0)
    val dither = GL.glIsEnabled(GL.GL_DITHER)
    try {
      if (analyze && dither) GL.glDisable(GL.GL_DITHER)
      for (i in (if (analyze) 0 else 2)..2) {
        val framebuffer = when (i) {
          0 -> fbo[0]
          1 -> fbo[next]
          else -> 0
        }
        GL.glBindFramebuffer(GL.GL_FRAMEBUFFER, framebuffer)
        GL.glActiveTexture(GL.GL_TEXTURE0)
        GL.glBindTexture(GL.GL_TEXTURE_2D, if (i == 1) tex[previous] else image)
        GL.glActiveTexture(GL.GL_TEXTURE1)
        GL.glBindTexture(GL.GL_TEXTURE_2D, when (i) {
          0 -> 0
          1 -> tex[0]
          else -> tex[if (analyze) next else previous]
        })
        GL.glUseProgram(programs[i])
        when (i) {
          0 -> GL.glViewport(0, 0, 1, 512)
          1 -> {
            GL.glViewport(0, 0, 2, 1)
            GL.glUniform1f(historyLocation, if (hasHistory) 1f else 0f)
          }
          else -> {
            if (analyze && dither) GL.glEnable(GL.GL_DITHER)
            GL.glViewport(0, 0, width, height)
            GL.glUniform2f(sourceLocation, ratio, 1f)
            GL.glUniform2f(targetLocation, width.toFloat(), height.toFloat())
          }
        }
        GL.glDrawArrays(GL.GL_TRIANGLES, 0, 3)
      }
      if (analyze) previous = next
      lastPts = pts
      lastRatio = ratio
      lastStream = stream
      lastRevision = revision
    } catch (e: Exception) {
      if (analyze && dither) GL.glEnable(GL.GL_DITHER)
      throw e
    } finally {
      GL.glBindTexture(GL.GL_TEXTURE_2D, 0)
      GL.glActiveTexture(GL.GL_TEXTURE0)
      GL.glDisableVertexAttribArray(0)
      GL.glBindBuffer(GL.GL_ARRAY_BUFFER, 0)
    }
  }

  fun release() {
    GL.glDeleteFramebuffers(fbo.size, fbo, 0)
    GL.glDeleteTextures(tex.size, tex, 0)
    GL.glDeleteBuffers(1, quad, 0)
    programs.filter { it != 0 }.forEach { GL.glDeleteProgram(it) }
  }
}

// Only command errors leave GL state defined. Never retry out-of-memory, context loss
// or an unknown error as a crop failure.
internal fun recoverableCropError(error: Int): Boolean = when (error) {
  GL.GL_INVALID_ENUM, GL.GL_INVALID_VALUE, GL.GL_INVALID_OPERATION, GL.GL_INVALID_FRAMEBUFFER_OPERATION -> true
  else -> false
}

internal inline fun drawWithCropFallback(
  enabled: Boolean,
  readError: () -> Int,
  drawCrop: () -> Unit,
  disableCrop: (Int, Exception?) -> Unit,
  drawFrame: () -> Unit,
): Int {
  if (enabled) {
    // Errors already present belong to the shared presentation path.
    val before = readError()
    if (before != GL.GL_NO_ERROR) return before
    val failure = try {
      drawCrop()
      null
    } catch (e: Exception) {
      e
    }
    val error = readError()
    if (error == GL.GL_NO_ERROR && failure == null) return GL.GL_NO_ERROR
    if (error != GL.GL_NO_ERROR && !recoverableCropError(error)) return error
    disableCrop(error, failure)
    val cleanup = readError()
    if (cleanup != GL.GL_NO_ERROR) return cleanup
  }
  drawFrame()
  return readError()
}
