/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

/*
 * Atomic no-overwrite rename for sidecar files through renameat2(RENAME_NOREPLACE).
 *
 * Paths arrive as standard UTF-8 byte arrays so supplementary characters keep their bytes.
 * Returns 0 on success or -errno on failure. Kernels without renameat2 report -ENOSYS, and
 * callers fail closed instead of using a replacing rename.
 */

#include <errno.h>
#include <fcntl.h>
#include <jni.h>
#include <string.h>
#include <sys/syscall.h>
#include <unistd.h>
#include <vector>

#ifndef RENAME_NOREPLACE
#define RENAME_NOREPLACE (1 << 0)
#endif

extern "C" JNIEXPORT jint JNICALL
Java_app_infinity_mpvz_utils_permission_StorageRenameNative_nativeRenameNoReplace(
    JNIEnv *env, jclass /*clazz*/, jbyteArray oldPath, jbyteArray newPath) {
  if (oldPath == nullptr || newPath == nullptr)
    return -EINVAL;
  const jsize oldLen = env->GetArrayLength(oldPath);
  const jsize newLen = env->GetArrayLength(newPath);
  if (oldLen <= 0 || newLen <= 0)
    return -EINVAL;
  std::vector<char> oldBuf(static_cast<size_t>(oldLen) + 1, '\0');
  std::vector<char> newBuf(static_cast<size_t>(newLen) + 1, '\0');
  env->GetByteArrayRegion(oldPath, 0, oldLen, reinterpret_cast<jbyte *>(oldBuf.data()));
  env->GetByteArrayRegion(newPath, 0, newLen, reinterpret_cast<jbyte *>(newBuf.data()));
  if (env->ExceptionCheck())
    return -EINVAL;
  // Paths are NUL-terminated C strings; reject embedded NUL bytes.
  if (strlen(oldBuf.data()) != static_cast<size_t>(oldLen) ||
      strlen(newBuf.data()) != static_cast<size_t>(newLen))
    return -EINVAL;
  int result;
  int error;
#if defined(__NR_renameat2)
  result = static_cast<int>(syscall(__NR_renameat2, AT_FDCWD, oldBuf.data(), AT_FDCWD,
                                    newBuf.data(), RENAME_NOREPLACE));
  error = result == 0 ? 0 : errno;
#else
  result = -1;
  error = ENOSYS;
#endif
  return result == 0 ? 0 : -error;
}
