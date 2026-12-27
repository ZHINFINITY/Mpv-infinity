/* Headless GLES 2 regression fixture for the three Native Flow passes.
 * Receives 640x480 RGB frames, reports the locked inset and visible dimensions.
 * Compile without NDEBUG so every GL and shader error fails the test.
 */
#include <EGL/egl.h>
#include <GLES2/gl2.h>
#include <assert.h>
#include <stdio.h>
#include <stdlib.h>
static void add(GLuint p, int type, char *src) {
  int ok;
  char log[4096];
  GLuint s = glCreateShader(type);
  glShaderSource(s, 1, (const char **)&src, NULL);
  glCompileShader(s);
  glGetShaderiv(s, GL_COMPILE_STATUS, &ok);
  if (!ok) {
    glGetShaderInfoLog(s, sizeof log, 0, log);
    fprintf(stderr, "%s", log);
    exit(1);
  }
  glAttachShader(p, s);
  glDeleteShader(s);
}
static GLuint make(int i) {
  char name[50], text[32768] = {};
  sprintf(name, "stage%d.frag", i);
  FILE *f = fopen(name, "r");
  assert(f);
  size_t length = fread(text, 1, sizeof(text) - 1, f);
  assert(length > 0 && feof(f));
  fclose(f);
  GLuint p = glCreateProgram();
  add(p, GL_VERTEX_SHADER,
      "attribute vec2 position;varying highp vec2 uv0; void "
      "main(){uv0=position*0.5+0.5;gl_Position=vec4(position,0.,1.);}");
  add(p, GL_FRAGMENT_SHADER, text);
  glBindAttribLocation(p, 0, "position");
  glLinkProgram(p);
  int linked;
  glGetProgramiv(p, GL_LINK_STATUS, &linked);
  assert(linked);
  glUseProgram(p);
  glUniform1i(glGetUniformLocation(p, "image0"), 0);
  glUniform1i(glGetUniformLocation(p, "aux"), 1);
  glUniform2f(glGetUniformLocation(p, "input_size"), 640, 480);
  glUniform2f(glGetUniformLocation(p, "target_size"), 960, 432);
  return p;
}
static void texture(GLuint id, int w, int h, void *data) {
  glBindTexture(GL_TEXTURE_2D, id);
  glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER,
                  data ? GL_LINEAR : GL_NEAREST);
  glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER,
                  data ? GL_LINEAR : GL_NEAREST);
  glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
  glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
  int fmt = data ? GL_RGB : GL_RGBA;
  glTexImage2D(GL_TEXTURE_2D, 0, fmt, w, h, 0, fmt, GL_UNSIGNED_BYTE, data);
}
int main() {
  EGLDisplay d = eglGetDisplay(EGL_DEFAULT_DISPLAY);
  assert(eglInitialize(d, 0, 0));
  eglBindAPI(EGL_OPENGL_ES_API);
  EGLConfig conf;
  int n;
  int a[] = {EGL_SURFACE_TYPE,
             EGL_PBUFFER_BIT,
             EGL_RENDERABLE_TYPE,
             EGL_OPENGL_ES2_BIT,
             EGL_RED_SIZE,
             8,
             EGL_GREEN_SIZE,
             8,
             EGL_BLUE_SIZE,
             8,
             EGL_NONE};
  assert(eglChooseConfig(d, a, &conf, 1, &n) && n);
  EGLContext c =
      eglCreateContext(d, conf, EGL_NO_CONTEXT,
                       (int[]){EGL_CONTEXT_CLIENT_VERSION, 2, EGL_NONE});
  EGLSurface surf = eglCreatePbufferSurface(
      d, conf, (int[]){EGL_WIDTH, 960, EGL_HEIGHT, 432, EGL_NONE});
  assert(eglMakeCurrent(d, surf, surf, c));
  GLuint tex[4], fb[3] = {}, p[3];
  glGenTextures(4, tex);
  glGenFramebuffers(3, fb);
  for (int i = 0; i < 3; i++) {
    p[i] = make(i);
    texture(tex[i], i ? 2 : 1, i ? 1 : 512, NULL);
    glBindFramebuffer(GL_FRAMEBUFFER, fb[i]);
    glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D,
                           tex[i], 0);
    assert(glCheckFramebufferStatus(GL_FRAMEBUFFER) == GL_FRAMEBUFFER_COMPLETE);
  }
  int previous = 1, hasHistory = 0;
  float points[] = {-1, -1, 3, -1, -1, 3};
  glVertexAttribPointer(0, 2, GL_FLOAT, 0, 0, points);
  glEnableVertexAttribArray(0);
  glDisable(GL_DITHER);
  static unsigned char pic[640 * 480 * 3], out[960 * 432 * 4];
  while (fread(pic, sizeof pic, 1, stdin) == 1) {
    glActiveTexture(GL_TEXTURE0);
    texture(tex[3], 640, 480, pic);
    int next = 3 - previous;
    int inset = 0;
    for (int i = 0; i < 3; i++) {
      glBindFramebuffer(GL_FRAMEBUFFER, i == 0 ? fb[0] : i == 1 ? fb[next] : 0);
      glActiveTexture(GL_TEXTURE0);
      glBindTexture(GL_TEXTURE_2D, i == 1 ? tex[previous] : tex[3]);
      glActiveTexture(GL_TEXTURE1);
      glBindTexture(GL_TEXTURE_2D, i == 0 ? 0 : i == 1 ? tex[0] : tex[next]);
      glUseProgram(p[i]);
      glViewport(0, 0,
                 i == 2   ? 960
                 : i == 1 ? 2
                          : 1,
                 i == 0   ? 512
                 : i == 1 ? 1
                          : 432);
      if (i == 1)
        glUniform1f(glGetUniformLocation(p[1], "hasHistory"), hasHistory);
      glDrawArrays(GL_TRIANGLES, 0, 3);
      if (i == 1) {
        unsigned char st[8];
        glReadPixels(0, 0, 2, 1, GL_RGBA, GL_UNSIGNED_BYTE, st);
        inset = st[0];
      }
      assert(glGetError() == 0);
    }
    previous = next;
    hasHistory = 1;
    glReadPixels(0, 0, 960, 432, GL_RGBA, GL_UNSIGNED_BYTE, out);
    assert(glGetError() == 0);
    int minX = 960, minY = 432, maxX = -1, maxY = -1;
    for (int y = 0; y < 432; y++) {
      for (int x = 0; x < 960; x++) {
        if (out[(y * 960 + x) * 4] > 35) {
          if (x < minX) minX = x;
          if (x > maxX) maxX = x;
          if (y < minY) minY = y;
          if (y > maxY) maxY = y;
        }
      }
    }
    printf("%d %d %d\n", inset, maxX == -1 ? 0 : maxX - minX + 1,
           maxY == -1 ? 0 : maxY - minY + 1);
  }
  eglMakeCurrent(d, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT);
  eglDestroySurface(d, surf);
  eglDestroyContext(d, c);
  eglTerminate(d);
  return ferror(stdin) ? 1 : 0;
}
