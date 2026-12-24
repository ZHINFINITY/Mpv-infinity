/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

/*
 * Atomic no-overwrite rename for sidecar files through renameat2(RENAME_NOREPLACE).
 *
 * Returns 0 on success or -errno on failure. Kernels without renameat2 report -ENOSYS, and
 * callers fail closed instead of using a replacing rename.
 */

#include <errno.h>
#include <fcntl.h>
#include <jni.h>
#include <sys/syscall.h>
#include <unistd.h>

#ifndef RENAME_NOREPLACE
#define RENAME_NOREPLACE (1 << 0)
#endif

extern "C" JNIEXPORT jint JNICALL
Java_app_infinity_mpvz_utils_permission_StorageRenameNative_nativeRenameNoReplace(
    JNIEnv *env, jclass /*clazz*/, jstring oldPath, jstring newPath) {
  if (oldPath == nullptr || newPath == nullptr)
    return -EINVAL;
  const char *oldChars = env->GetStringUTFChars(oldPath, nullptr);
  if (oldChars == nullptr)
    return -ENOMEM;
  const char *newChars = env->GetStringUTFChars(newPath, nullptr);
  if (newChars == nullptr) {
    env->ReleaseStringUTFChars(oldPath, oldChars);
    return -ENOMEM;
  }
  int result;
  int error;
#if defined(__NR_renameat2)
  result = static_cast<int>(
      syscall(__NR_renameat2, AT_FDCWD, oldChars, AT_FDCWD, newChars, RENAME_NOREPLACE));
  error = result == 0 ? 0 : errno;
#else
  result = -1;
  error = ENOSYS;
#endif
  env->ReleaseStringUTFChars(oldPath, oldChars);
  env->ReleaseStringUTFChars(newPath, newChars);
  return result == 0 ? 0 : -error;
}
