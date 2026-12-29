#!/usr/bin/env bash
set -euo pipefail

ROOT="${GITHUB_WORKSPACE:-$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)}"
MPV_BUILDER_DIR="${MPV_BUILDER_DIR:-$ROOT/native-builder}"
MPV_SOURCE_DIR="${MPV_SOURCE_DIR:-$ROOT/mpv-source}"
BUILDSCRIPTS="$MPV_BUILDER_DIR/buildscripts"
EXPECTED_BUILDER_REVISION="1efc82739f6f7034cd63e7ee8b3ec5431df27467"
EXPECTED_MPV_REVISION="d5668d1c98d71ba5a9e5315da433b5d4be42a661"
EXPECTED_FFMPEG_REVISION="f2c5162b7c4b3e8835de270ff78cecc524decad1"
EXPECTED_FFMPEG_REPOSITORY="https://github.com/FongMi/FFmpeg.git"

[[ -d "$BUILDSCRIPTS" ]] || { echo "Missing pinned Android MPV build tools: $BUILDSCRIPTS" >&2; exit 1; }
actual_builder_revision="$(git -C "$MPV_BUILDER_DIR" rev-parse HEAD 2>/dev/null || true)"
[[ "$actual_builder_revision" == "$EXPECTED_BUILDER_REVISION" ]] || {
  echo "Unexpected Android MPV builder revision: expected $EXPECTED_BUILDER_REVISION, got ${actual_builder_revision:-not-a-git-checkout}" >&2
  exit 1
}
actual_mpv_revision="$(git -C "$MPV_SOURCE_DIR" rev-parse HEAD 2>/dev/null || true)"
[[ "$actual_mpv_revision" == "$EXPECTED_MPV_REVISION" ]] || {
  echo "Unexpected MPV source revision: expected Pinned $EXPECTED_MPV_REVISION, got ${actual_mpv_revision:-not-a-git-checkout}" >&2
  exit 1
}
[[ -n "${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}" ]] || { echo "ANDROID_HOME/ANDROID_SDK_ROOT is required" >&2; exit 1; }
export ANDROID_HOME="${ANDROID_HOME:-$ANDROID_SDK_ROOT}"
export ANDROID_SDK_ROOT="$ANDROID_HOME"
export MPV_SOURCE_DIR
export MPVFLOW_ROOT="$ROOT"
export DONT_BUILD_RELEASE=1
export CACHE_MODE=none
export cores="${MPVFLOW_MPV_BUILD_CORES:-2}"
export NDK_LIBS_OUT="$MPV_BUILDER_DIR/app/src/main/libs"
mkdir -p "$NDK_LIBS_OUT"

python3 - \
  "$BUILDSCRIPTS/include/ci.sh" \
  "$BUILDSCRIPTS/include/depinfo.sh" \
  "$BUILDSCRIPTS/include/download-deps.sh" \
  "$BUILDSCRIPTS/scripts/libplacebo.sh" \
  "$MPV_BUILDER_DIR/app/src/main/jni/Android.mk" \
  "$BUILDSCRIPTS/scripts/mpv.sh" \
  "$BUILDSCRIPTS/scripts/ffmpeg.sh" \
  "$BUILDSCRIPTS/scripts/libbluray.sh" \
  "$BUILDSCRIPTS/scripts/libarchive.sh" \
  "$EXPECTED_FFMPEG_REVISION" \
  "$EXPECTED_FFMPEG_REPOSITORY" <<'PY'
from pathlib import Path
import sys

ci_path, depinfo_path, download_path, libplacebo_path, android_mk_path, mpv_script_path, ffmpeg_script_path, libbluray_script_path, libarchive_script_path = map(Path, sys.argv[1:10])
ffmpeg_revision, ffmpeg_repository = sys.argv[10:12]
lines = ci_path.read_text().splitlines()
expected = [
    'msg "Fetching mpv"',
    "mkdir -p deps/mpv",
    "$WGET https://github.com/mpv-player/mpv/archive/master.tar.gz -O master.tgz",
    "tar -xzf master.tgz -C deps/mpv --strip-components=1",
    "rm master.tgz",
]
starts = [i for i, line in enumerate(lines) if line.strip() == expected[0]]
if len(starts) != 1 or [line.strip() for line in lines[starts[0]:starts[0] + len(expected)]] != expected:
    raise SystemExit(f"Expected one pristine-mpv download block in {ci_path}; refusing unpinned build")
start = starts[0]
indent = lines[start][:len(lines[start]) - len(lines[start].lstrip())]
replacement = [
    f'{indent}msg "Using pinned MPV source checkout"',
    f'{indent}rm -rf deps/mpv',
    f'{indent}mkdir -p deps/mpv',
    f'{indent}git -C "$MPV_SOURCE_DIR" archive HEAD | tar -x -C deps/mpv',
]
lines[start:start + len(expected)] = replacement
ci = "\n".join(lines) + "\n"
for old, new in (
    ("./buildall.sh --only-deps mpv", "./buildall.sh --arch arm64 --only-deps mpv"),
    ("./buildall.sh -n mpv", "./buildall.sh --arch arm64 -n mpv"),
    ("./buildall.sh -n\n", "./buildall.sh --arch arm64 -n\n"),
):
    if ci.count(old) != 1:
        raise SystemExit(f"Expected exactly one {old!r} in {ci_path}, found {ci.count(old)}")
    ci = ci.replace(old, new, 1)
download_marker = "IN_CI=1 ./include/download-deps.sh\n"
if ci.count(download_marker) != 1:
    raise SystemExit(f"Expected one dependency download step in {ci_path}; refusing unsafe patch")
symver_patch = 'python3 "$GITHUB_WORKSPACE/scripts/patch-ffmpeg-symver.py" deps/ffmpeg/configure\n'
flow_prepare = 'python3 "$MPVFLOW_ROOT/scripts/prepare-mpvflow.py" --mpv-dir deps/mpv --libplacebo-dir deps/libplacebo\n'
vulkan_headers_prepare = 'python3 "$MPVFLOW_ROOT/scripts/prepare-mpvflow-vulkan-headers.py" "$PWD"\n'
ci = ci.replace(download_marker, download_marker + symver_patch + flow_prepare, 1)
if ci.count(flow_prepare) != 1:
    raise SystemExit(f"Expected exactly one Flow preparation call in {ci_path}; refusing to stage mismatched Vulkan headers")
ci = ci.replace(flow_prepare, flow_prepare + vulkan_headers_prepare, 1)
ci_path.write_text(ci)
print("Prepared the pinned Android MPV builder, FFmpeg probe, and MPVFlow sources before dependency compilation")

download = download_path.read_text()
ffmpeg_clone = (
    "# ffmpeg\n"
    "if [ ! -d ffmpeg ]; then\n"
    "\targs=()\n"
    '\t[ $IN_CI -eq 1 ] && args+=(--depth=1 -b "$v_ci_ffmpeg")\n'
    '\tgit clone https://github.com/FFmpeg/FFmpeg ffmpeg "${args[@]}"\n'
    "fi"
)
if download.count(ffmpeg_clone) != 1:
    raise SystemExit(f"Expected one stock FFmpeg clone in {download_path}; refusing unpinned source")
ffmpeg_pinned_clone = (
    "# ffmpeg\n"
    "if [ ! -d ffmpeg ]; then\n"
    "\tgit init ffmpeg\n"
    f'\tgit -C ffmpeg remote add origin "{ffmpeg_repository}"\n'
    f"\tgit -C ffmpeg fetch --depth=1 origin {ffmpeg_revision}\n"
    "\tgit -C ffmpeg checkout --detach FETCH_HEAD\n"
    "fi\n"
    'ffmpeg_actual="$(git -C ffmpeg rev-parse HEAD)"\n'
    'ffmpeg_origin="$(git -C ffmpeg remote get-url origin)"\n'
    f'if [ "$ffmpeg_actual" != "{ffmpeg_revision}" ] || [ "$ffmpeg_origin" != "{ffmpeg_repository}" ]; then\n'
    '\techo "Unexpected FFmpeg source: origin=$ffmpeg_origin revision=$ffmpeg_actual" >&2\n'
    '\texit 1\n'
    "fi"
)
download = download.replace(ffmpeg_clone, ffmpeg_pinned_clone, 1)
print(f"Pinned FongMi/FFmpeg {ffmpeg_revision} from {ffmpeg_repository}")

libplacebo_clone = "[ ! -d libplacebo ] && git clone --recursive https://github.com/haasn/libplacebo"
if download.count(libplacebo_clone) != 1:
    raise SystemExit(f"Expected one unpinned libplacebo clone in {download_path}")
libplacebo_revision = "63659d96d1bff7d7a5a1368e9538056a193fc6fb"
libplacebo_pinned_clone = (
    "if [ ! -d libplacebo ]; then\n"
    "\tgit clone https://github.com/FongMi/libplacebo.git libplacebo\n"
    "fi"
)
download = download.replace(
    libplacebo_clone,
    libplacebo_pinned_clone + "\n" +
    "git -C libplacebo remote set-url origin https://github.com/FongMi/libplacebo.git\n" +
    f"git -C libplacebo fetch --depth=1 origin {libplacebo_revision}\n" +
    "git -C libplacebo checkout --detach FETCH_HEAD\n" +
    f'libplacebo_actual="$(git -C libplacebo rev-parse HEAD)"\n' +
    f'if [ "$libplacebo_actual" != "{libplacebo_revision}" ]; then\n' +
    '    echo "Unexpected Pinned libplacebo source: $libplacebo_actual" >&2\n' +
    "    exit 1\n" +
    "fi\n" +
    "git -C libplacebo submodule update --init --recursive",
    1,
)
print(f"Pinned Mpv-infinity FongMi/libplacebo {libplacebo_revision}")

glslang_revision = "d1af4663be4afac702c852479b233a93272165b9"
glslang_insert_after = "git -C libplacebo submodule update --init --recursive\n"
if download.count(glslang_insert_after) != 1:
    raise SystemExit(f"Expected one pinned libplacebo submodule update in {download_path}")
glslang_download = (
    "if [ ! -d glslang/.git ]; then\n"
    "\tgit init glslang\n"
    "\tgit -C glslang remote add origin https://github.com/KhronosGroup/glslang.git\n"
    "fi\n"
    f"git -C glslang fetch --depth 1 origin {glslang_revision}\n"
    "git -C glslang checkout --detach FETCH_HEAD\n"
    "git -C glslang submodule update --init --recursive --depth 1\n"
)
download = download.replace(glslang_insert_after, glslang_insert_after + glslang_download, 1)
lua_source_original = (
    "# lua\n"
    "if [ ! -d lua ]; then\n"
    "\tmkdir lua\n"
    "\t$WGET https://www.lua.org/ftp/lua-$v_lua.tar.gz -O - | \\\n"
    "\t\ttar -xz -C lua --strip-components=1\n"
    "fi\n"
)
if download.count(lua_source_original) != 1:
    raise SystemExit(f"Expected one pinned Lua source download block in {download_path}; refusing unverified fallback")
lua_source_replacement = """# lua
if [ ! -d lua ]; then
	if [ "$v_lua" != "5.2.4" ]; then
		echo "Unexpected Lua source version: $v_lua" >&2
		exit 1
	fi
	lua_sha256=b9e2e4aad6789b3b63a056d442f7b39f0ecfca3ae0f1fc0ae4e9614401b69f4b
	lua_archive=$(mktemp)
	lua_primary_ok=0
	if curl --fail --location --silent --show-error --retry 1 --retry-all-errors --connect-timeout 10 --max-time 45 "https://www.lua.org/ftp/lua-$v_lua.tar.gz" -o "$lua_archive"; then
		if echo "$lua_sha256  $lua_archive" | sha256sum --check --status; then
			lua_primary_ok=1
		fi
	fi
	if [ "$lua_primary_ok" -ne 1 ]; then
		echo "Official Lua source fetch failed or checksum mismatched; using verified OSUOSL mirror" >&2
		rm -f "$lua_archive"
		lua_archive=$(mktemp)
		curl --fail --location --silent --show-error --retry 2 --retry-all-errors --connect-timeout 10 --max-time 60 "https://ftp2.osuosl.org/pub/blfs/conglomeration/lua/lua-$v_lua.tar.gz" -o "$lua_archive"
	fi
	echo "$lua_sha256  $lua_archive" | sha256sum --check -
	mkdir lua
	tar -xz -C lua --strip-components=1 -f "$lua_archive"
	rm -f "$lua_archive"
fi
"""
download = download.replace(lua_source_original, lua_source_replacement, 1)
download_path.write_text(download)
print(f"Pinned Android SPIR-V compiler glslang {glslang_revision}")
print("Pinned Lua 5.2.4 with official-checksum verification and OSUOSL fallback")

ffmpeg_script = ffmpeg_script_path.read_text()
ffmpeg_gpl_switch = "--disable-static --enable-shared --enable-{gpl,version3}"
if ffmpeg_script.count(ffmpeg_gpl_switch) != 1:
    raise SystemExit(f"Expected one FFmpeg GPL configure switch in {ffmpeg_script_path}")
if "--extra-version=" in ffmpeg_script:
    raise SystemExit(f"Unexpected pre-existing FFmpeg version suffix in {ffmpeg_script_path}")
ffmpeg_version_suffix = f"mpvflow-pinned-{ffmpeg_revision}"
ffmpeg_script_replacement = (
    "--disable-static --enable-shared --disable-gpl --disable-nonfree --enable-version3\n"
    f"\t--extra-version={ffmpeg_version_suffix}"
)
ffmpeg_script_path.write_text(ffmpeg_script.replace(
    ffmpeg_gpl_switch,
    ffmpeg_script_replacement,
    1,
))
print(
    "Configured FFmpeg as LGPLv3-or-later with GPL/nonfree disabled and embedded "
    f"{ffmpeg_version_suffix}"
)

libplacebo_script = libplacebo_path.read_text()
libplacebo_setup = "unset CC CXX\nmeson setup $build --cross-file \"$prefix_dir\"/crossfile.txt \\\n\t-Dvulkan=enabled -Ddemos=false\n"
libplacebo_setup_replacement = '''unset CC CXX
glslang_build="$DIR/deps/glslang/_build$ndk_suffix"
cmake -S "$DIR/deps/glslang" -B "$glslang_build" -G Ninja \\
\t-DCMAKE_TOOLCHAIN_FILE="$DIR/sdk/android-ndk-${v_ndk}/build/cmake/android.toolchain.cmake" \\
\t-DANDROID_ABI=arm64-v8a -DANDROID_PLATFORM=android-28 -DANDROID_STL=c++_shared \\
\t-DCMAKE_BUILD_TYPE=Release -DCMAKE_INSTALL_PREFIX="$prefix_dir" \\
\t-DCMAKE_INSTALL_LIBDIR=lib -DCMAKE_INSTALL_INCLUDEDIR=include \\
\t-DCMAKE_POSITION_INDEPENDENT_CODE=ON -DBUILD_SHARED_LIBS=OFF \\
\t-DGLSLANG_ENABLE_INSTALL=ON -DGLSLANG_TESTS=OFF \\
\t-DENABLE_GLSLANG_BINARIES=OFF -DENABLE_SPIRV=ON -DENABLE_SPVREMAPPER=OFF \\
\t-DENABLE_HLSL=OFF -DENABLE_OPT=OFF -DENABLE_PCH=OFF
cmake --build "$glslang_build" --parallel "$cores"
cmake --install "$glslang_build"
for library in libSPIRV.a libglslang.a libglslang-default-resource-limits.a; do
\t[ -f "$prefix_dir/lib/$library" ] || { echo "Missing Android glslang library: $prefix_dir/lib/$library" >&2; exit 1; }
done
export CPPFLAGS="${CPPFLAGS:-} -I$prefix_dir/include"
export LDFLAGS="${LDFLAGS:-} -L$prefix_dir/lib -lc++"
meson setup $build --cross-file "$prefix_dir"/crossfile.txt \\
\t-Dvulkan=enabled -Dglslang=enabled -Dvulkan-sdk="$prefix_dir" \\
\t-Dvk-proc-addr=disabled -Dopengl=enabled -Ddefault_library=shared -Ddemos=false
'''
if libplacebo_script.count(libplacebo_setup) != 1:
    raise SystemExit(f"Expected one Vulkan-enabled libplacebo setup in {libplacebo_path}")
libplacebo_path.write_text(libplacebo_script.replace(libplacebo_setup, libplacebo_setup_replacement, 1))
print("Cross-built static Android glslang and required Vulkan/SPIR-V compilation in shared libplacebo; retained OpenGL")

mpv_script = mpv_script_path.read_text()
mpv_vulkan_option = "\t-Dmanpage-build=disabled\n"
if mpv_script.count(mpv_vulkan_option) != 1:
    raise SystemExit(f"Expected one MPV Meson options block in {mpv_script_path}")
mpv_script_path.write_text(mpv_script.replace(
    mpv_vulkan_option,
    mpv_vulkan_option.rstrip("\n") + " -Dgpl=false -Dvulkan=enabled -Dlibbluray=enabled -Dlibarchive=enabled -Ddvdnav=disabled -Dstrip=true\n",
    1,
))
print("Disabled MPV's GPL/DVD-navigation features; required Vulkan and LGPL Blu-ray support")

android_mk = android_mk_path.read_text()
mpv_block = """include $(CLEAR_VARS)
LOCAL_MODULE := libmpv
LOCAL_SRC_FILES := $(PREFIX)/lib/libmpv.so
LOCAL_EXPORT_C_INCLUDES := $(PREFIX)/include
include $(PREBUILT_SHARED_LIBRARY)
"""
if android_mk.count(mpv_block) != 1:
    raise SystemExit(f"Expected exactly one libmpv prebuilt module in {android_mk_path}")
android_mk = android_mk.replace(
    mpv_block,
    mpv_block + "\n" + """include $(CLEAR_VARS)
LOCAL_MODULE := libplacebo
LOCAL_SRC_FILES := $(PREFIX)/lib/libplacebo.so
include $(PREBUILT_SHARED_LIBRARY)
\ninclude $(CLEAR_VARS)
LOCAL_MODULE := libudfread
LOCAL_SRC_FILES := $(PREFIX)/lib/libudfread.so
include $(PREBUILT_SHARED_LIBRARY)
""",
    1,
)
mpv_player_dependencies = "LOCAL_SHARED_LIBRARIES := swscale avcodec mpv"
if android_mk.count(mpv_player_dependencies) != 1:
    raise SystemExit(f"Expected exactly one libplayer dependency list in {android_mk_path}")
android_mk_path.write_text(android_mk.replace(
    mpv_player_dependencies,
    "LOCAL_SHARED_LIBRARIES := swscale avcodec mpv udfread placebo",
    1,
))
print("Registered libplacebo.so and libudfread.so in ndk-build so the runtime APK stages both dependencies")

depinfo = depinfo_path.read_text()
qairt_dependency = "dep_mpv=(ffmpeg libass lua libplacebo qairt)"
if depinfo.count(qairt_dependency) != 1:
    raise SystemExit(f"Expected one MPV dependency list containing QAIRT in {depinfo_path}")
depinfo = depinfo.replace(qairt_dependency, "dep_mpv=(ffmpeg libass lua libplacebo libbluray libarchive)", 1)
libxml2_version = "v_libxml2=2.15.2\n"
if depinfo.count(libxml2_version) != 1 or "v_libbluray=" in depinfo or "v_libarchive=" in depinfo:
    raise SystemExit(f"Unexpected libarchive, libbluray or libxml2 version metadata in {depinfo_path}")
depinfo = depinfo.replace(libxml2_version, libxml2_version + "v_libbluray=1.4.1\nv_libarchive=3.7.7\n", 1)
placebo_dependency = "dep_libplacebo=()\n"
if depinfo.count(placebo_dependency) != 1 or "dep_libbluray=" in depinfo or "dep_libarchive=" in depinfo:
    raise SystemExit(f"Unexpected libarchive or libbluray dependency metadata in {depinfo_path}")
depinfo = depinfo.replace(placebo_dependency, placebo_dependency + "dep_libbluray=()\ndep_libarchive=()\n", 1)
if depinfo.count("v_ci_ffmpeg=n8.0.1") != 1:
    raise SystemExit(f"Expected the pinned FFmpeg 8.0.1 line in {depinfo_path}")
depinfo = depinfo.replace("v_ci_ffmpeg=n8.0.1", f"v_ci_ffmpeg={ffmpeg_revision}", 1)
cache_marker = "-libxml2-${v_libxml2}-fontconfig-"
if depinfo.count(cache_marker) != 1:
    raise SystemExit(f"Expected one dependency-cache key marker in {depinfo_path}")
depinfo_path.write_text(depinfo.replace(
    cache_marker,
    "-libxml2-${v_libxml2}-libbluray-${v_libbluray}-libarchive-${v_libarchive}-fontconfig-",
    1,
))
print(f"Excluded unused QAIRT; pinned Pinned FFmpeg {ffmpeg_revision}, LGPL libbluray 1.4.1 and libarchive 3.7.7 for the arm64 AAR ABI")

libbluray_build_script = '''#!/bin/bash -e
. ../../include/path.sh
build=_build$ndk_suffix
if [ "$1" == "build" ]; then
    true
elif [ "$1" == "clean" ]; then
    rm -rf "$build"
    exit 0
else
    exit 255
fi
unset CC CXX
meson setup "$build" --cross-file "$prefix_dir/crossfile.txt" -Ddefault_library=static \\
    -Denable_tools=false \\
    -Denable_docs=false \\
    -Denable_devtools=false \\
    -Denable_examples=false \\
    -Dbdj_jar=disabled \\
    -Dembed_udfread=false \\
    -Dfontconfig=disabled \\
    -Dfreetype=disabled \\
    -Dlibxml2=enabled
ninja -C "$build" -j"$cores"
DESTDIR="$prefix_dir" ninja -C "$build" install
pc="$prefix_dir/lib/pkgconfig/libbluray.pc"
if ! grep -q -- "-ludfread" "$pc"; then
    "${SED:-sed}" -i.bak '/^Libs:/ s/$/ -ludfread/' "$pc"
    rm -f "$pc.bak"
fi
'''
if libbluray_script_path.exists() and libbluray_script_path.read_text() != libbluray_build_script:
    raise SystemExit(f"Refusing to overwrite an unexpected libbluray builder: {libbluray_script_path}")
libbluray_script_path.write_text(libbluray_build_script)
libbluray_script_path.chmod(0o755)
print(f"Prepared the pinned libbluray 1.4.1 Meson build with separate LGPL libudfread: {libbluray_script_path}")

libarchive_build_script = '''#!/bin/bash -e
. ../../include/path.sh
build=_build$ndk_suffix
if [ "$1" == "build" ]; then
	true
elif [ "$1" == "clean" ]; then
	rm -rf "$build"
	exit 0
else
	exit 255
fi
unset CC CXX
cmake -S . -B "$build" -G Ninja \\
	-DCMAKE_POLICY_VERSION_MINIMUM=3.5 \\
	-DCMAKE_TOOLCHAIN_FILE="$DIR/sdk/android-ndk-${v_ndk}/build/cmake/android.toolchain.cmake" \\
	-DANDROID_ABI=arm64-v8a -DANDROID_PLATFORM=android-28 \\
	-DCMAKE_BUILD_TYPE=Release -DCMAKE_INSTALL_PREFIX="$prefix_dir" \\
	-DCMAKE_INSTALL_LIBDIR=lib -DCMAKE_INSTALL_INCLUDEDIR=include \\
	-DCMAKE_POSITION_INDEPENDENT_CODE=ON -DBUILD_SHARED_LIBS=OFF \\
	-DENABLE_ZLIB=ON -DENABLE_BZip2=OFF -DENABLE_LZMA=OFF -DENABLE_ZSTD=OFF \\
	-DENABLE_LZ4=OFF -DENABLE_LZO=OFF -DENABLE_LIBB2=OFF \\
	-DENABLE_OPENSSL=OFF -DENABLE_MBEDTLS=OFF -DENABLE_NETTLE=OFF \\
	-DENABLE_LIBXML2=OFF -DENABLE_EXPAT=OFF \\
	-DENABLE_PCREPOSIX=OFF -DENABLE_PCRE2POSIX=OFF -DENABLE_LIBGCC=OFF \\
	-DENABLE_ICONV=OFF -DENABLE_ACL=OFF -DENABLE_XATTR=OFF \\
	-DENABLE_TAR=OFF -DENABLE_CPIO=OFF -DENABLE_CAT=OFF -DENABLE_UNZIP=OFF \\
	-DENABLE_TEST=OFF -DENABLE_COVERAGE=OFF -DENABLE_WERROR=OFF
cmake --build "$build" --parallel "$cores"
cmake --install "$build"
if ! grep -F '#define HAVE_ZLIB_H 1' "$build/config.h" >/dev/null; then
	echo "libarchive was configured without zlib; deflate-compressed ZIP entries would fail to read" >&2
	exit 1
fi
pc="$prefix_dir/lib/pkgconfig/libarchive.pc"
if [ ! -f "$pc" ]; then
	echo "libarchive install produced no pkg-config file: $pc" >&2
	exit 1
fi
if ! grep -q -- "-lz" "$pc"; then
	"${SED:-sed}" -i.bak '/^Libs:/ s/$/ -lz/' "$pc"
	rm -f "$pc.bak"
fi
'''
if libarchive_script_path.exists() and libarchive_script_path.read_text() != libarchive_build_script:
    raise SystemExit(f"Refusing to overwrite an unexpected libarchive builder: {libarchive_script_path}")
libarchive_script_path.write_text(libarchive_build_script)
libarchive_script_path.chmod(0o755)
print(f"Prepared the pinned static libarchive 3.7.7 CMake build that supplies MPV's archive:// stream: {libarchive_script_path}")
PY

LIBBLURAY_VERSION=1.4.1
LIBBLURAY_SHA256=76b5dc40097f28dca4ebb009c98ed51321b2927453f75cc72cf74acd09b9f449
LIBBLURAY_SOURCE="$BUILDSCRIPTS/deps/libbluray"
LIBBLURAY_ARCHIVE="$BUILDSCRIPTS/deps/libbluray-$LIBBLURAY_VERSION.tar.xz"
[[ ! -e "$LIBBLURAY_SOURCE" ]] || { echo "Refusing to reuse an existing libbluray source tree: $LIBBLURAY_SOURCE" >&2; exit 1; }
mkdir -p "$BUILDSCRIPTS/deps" "$LIBBLURAY_SOURCE"
curl -fsSL "https://downloads.videolan.org/pub/videolan/libbluray/$LIBBLURAY_VERSION/libbluray-$LIBBLURAY_VERSION.tar.xz" -o "$LIBBLURAY_ARCHIVE"
echo "$LIBBLURAY_SHA256  $LIBBLURAY_ARCHIVE" | sha256sum -c -
tar -xJf "$LIBBLURAY_ARCHIVE" -C "$LIBBLURAY_SOURCE" --strip-components=1
"$ROOT/scripts/patches/mpvlibandroid-pinned/patch-libbluray.sh" "$LIBBLURAY_SOURCE"
rm -f "$LIBBLURAY_ARCHIVE"

LIBARCHIVE_VERSION=3.8.9
LIBARCHIVE_SHA256=888c934f9d95648ecb9163dc8e23ab80a476ecb81a8f1154704a227b5b676dde
LIBARCHIVE_SOURCE="$BUILDSCRIPTS/deps/libarchive"
LIBARCHIVE_ARCHIVE="$BUILDSCRIPTS/deps/libarchive-$LIBARCHIVE_VERSION.tar.xz"
[[ ! -e "$LIBARCHIVE_SOURCE" ]] || { echo "Refusing to reuse an existing libarchive source tree: $LIBARCHIVE_SOURCE" >&2; exit 1; }
mkdir -p "$LIBARCHIVE_SOURCE"
curl -fsSL "https://github.com/libarchive/libarchive/releases/download/v$LIBARCHIVE_VERSION/libarchive-$LIBARCHIVE_VERSION.tar.xz" -o "$LIBARCHIVE_ARCHIVE"
echo "$LIBARCHIVE_SHA256  $LIBARCHIVE_ARCHIVE" | sha256sum -c -
tar -xJf "$LIBARCHIVE_ARCHIVE" -C "$LIBARCHIVE_SOURCE" --strip-components=1
rm -f "$LIBARCHIVE_ARCHIVE"

cd "$BUILDSCRIPTS"
./include/ci.sh install

cd "$ROOT"
python3 "$ROOT/scripts/prepare-mpvflow.py" --mpv-dir "$BUILDSCRIPTS/deps/mpv" --libplacebo-dir "$BUILDSCRIPTS/deps/libplacebo"

cd "$BUILDSCRIPTS"
./include/ci.sh build
MPV_PREFIX="$BUILDSCRIPTS/prefix/arm64/usr/local/lib"
MPV_LIBRARY="$MPV_PREFIX/libmpv.so"
MPV_BUILD_DIR="$BUILDSCRIPTS/deps/mpv/_build-arm64"
MPV_DEPENDENCIES="$MPV_BUILD_DIR/meson-info/intro-dependencies.json"
PLACEBO_LIBRARY="$MPV_PREFIX/libplacebo.so"
PLACEBO_PC="$MPV_PREFIX/pkgconfig/libplacebo.pc"
PLACEBO_INCLUDE_DIR="${MPV_PREFIX%/lib}/include/libplacebo"
API391_HEADER_ROOT="$ROOT/app/mpvflow-generated/libplacebo-api-391"
[[ -f "$MPV_LIBRARY" && -f "$PLACEBO_LIBRARY" && -f "$PLACEBO_PC" ]] || {
  echo "MPVFlow native prefix is missing libmpv, libplacebo, or libplacebo.pc" >&2
  exit 1
}
[[ -f "$MPV_DEPENDENCIES" ]] || {
  echo "MPVFlow MPV Meson dependency metadata is missing: $MPV_DEPENDENCIES" >&2
  exit 1
}
MPV_DYNAMIC_SYMBOLS="$(nm -D --defined-only "$MPV_LIBRARY" | awk '{print $NF}')"
if grep -Eq '^mpvflow_' <<<"$MPV_DYNAMIC_SYMBOLS"; then
  echo "MPVFlow internals remain dynamically exported from libmpv.so:" >&2
  grep -E '^mpvflow_' <<<"$MPV_DYNAMIC_SYMBOLS" >&2
  exit 1
fi
if ! grep -Eq '^mpv_create(@@[^[:space:]]+)?$' <<<"$MPV_DYNAMIC_SYMBOLS"; then
  echo "Stripped MPV runtime is missing its required public mpv_create API" >&2
  exit 1
fi
if readelf -W -S "$MPV_LIBRARY" | grep -Eq '\.(symtab|debug_|gnu_debugdata)'; then
  echo "MPVFlow libmpv.so still contains a static symbol/debug section after install stripping" >&2
  readelf -W -S "$MPV_LIBRARY" | grep -E '\.(symtab|debug_|gnu_debugdata)' >&2 || true
  exit 1
fi
echo "Verified libmpv.so strips local/debug symbols and hides all MPVFlow dynamic API names"
if ! strings -a "$MPV_LIBRARY" | grep -F 'archive://' >/dev/null; then
  echo "MPVFlow libmpv.so has no libarchive stream: archive:// ZIP playback would fail on device" >&2
  exit 1
fi
if readelf -d "$MPV_LIBRARY" | grep -F 'Shared library: [libarchive.so]' >/dev/null; then
  echo "MPVFlow libmpv.so must statically link libarchive; the AAR bundles no libarchive.so" >&2
  exit 1
fi
echo "Verified libmpv.so statically provides the archive:// stream used for in-place ZIP playback"
PLACEBO_VERSION="$(sed -n 's/^Version: *//p' "$PLACEBO_PC")"
[[ -n "$PLACEBO_VERSION" ]] || { echo "Could not read the installed libplacebo version" >&2; exit 1; }
if ! readelf -d "$MPV_LIBRARY" | grep -Eq 'Shared library: \[libplacebo\.so([.][0-9]+)*\]'; then
  echo "MPVFlow libmpv.so must dynamically use the shared libplacebo.so runtime" >&2
  exit 1
fi
if ! readelf -d "$MPV_LIBRARY" | grep -F 'Shared library: [libudfread.so]' >/dev/null; then
  echo "MPVFlow libmpv.so must retain its LGPL libudfread dependency through libbluray" >&2
  exit 1
fi
if readelf -d "$MPV_LIBRARY" | grep -Eq 'Shared library: \[libbluray\.so([.][0-9]+)*\]'; then
  echo "MPVFlow libmpv.so must statically link libbluray; the AAR does not bundle libbluray.so" >&2
  exit 1
fi
if ! strings -a "$MPV_LIBRARY" | grep -F 'libbluray' >/dev/null; then
  echo "MPVFlow libmpv.so is missing the required LGPL Blu-ray feature" >&2
  exit 1
fi
python3 - "$MPV_DEPENDENCIES" "$PLACEBO_VERSION" <<'PY'
import json
import sys

metadata_path, expected_version = sys.argv[1:]
with open(metadata_path, encoding="utf-8") as metadata_file:
    dependencies = json.load(metadata_file)
placebo_dependencies = [dependency for dependency in dependencies if dependency.get("name") == "libplacebo"]
if len(placebo_dependencies) != 1:
    raise SystemExit(
        "MPVFlow MPV Meson metadata must report exactly one libplacebo dependency; "
        f"found {len(placebo_dependencies)} in {metadata_path}"
    )
actual_version = placebo_dependencies[0].get("version")
if actual_version != expected_version:
    raise SystemExit(
        "MPVFlow MPV was configured against libplacebo "
        f"{actual_version}, but the shared runtime is {expected_version}"
    )
print(f"Verified MPV Meson libplacebo dependency version {actual_version}")
archive_dependencies = [dependency for dependency in dependencies if dependency.get("name") == "libarchive"]
if len(archive_dependencies) != 1:
    raise SystemExit(
        "MPVFlow MPV Meson metadata must report exactly one libarchive dependency so archive:// ZIP "
        f"playback stays compiled in; found {len(archive_dependencies)} in {metadata_path}"
    )
print(f"Verified MPV Meson libarchive dependency {archive_dependencies[0].get('version')}")
PY
echo "Verified libmpv.so dynamically uses shared libplacebo $PLACEBO_VERSION, matching Native Media3 Flow"
# Native Media3 must compile against the exact API-391 headers that built libplacebo.so.
python3 - "$PLACEBO_INCLUDE_DIR" "$API391_HEADER_ROOT" <<'PY'
import hashlib
import re
import shutil
import sys
from pathlib import Path

source = Path(sys.argv[1])
destination = Path(sys.argv[2])
config = source / "config.h"
if not config.is_file():
    raise SystemExit(f"Installed libplacebo headers are missing: {source}")
config_text = config.read_text(encoding="utf-8")
if not re.search(r"^#define\s+PL_API_VER\s+391\s*$", config_text, re.MULTILINE):
    raise SystemExit(f"Expected installed libplacebo PL_API_VER 391 in {config}")
required = ("config.h", "common.h", "gpu.h", "log.h", "renderer.h", "shaders.h", "vulkan.h")
missing = [name for name in required if not (source / name).is_file()]
if missing:
    raise SystemExit(f"Installed API-391 libplacebo headers are incomplete: {missing}")
if destination.exists():
    shutil.rmtree(destination)
target = destination / "libplacebo"
destination.mkdir(parents=True, exist_ok=True)
shutil.copytree(source, target)
files = sorted(path for path in target.rglob("*") if path.is_file())
if not files:
    raise SystemExit(f"No installed libplacebo headers found under {target}")
manifest = destination / "PINNED_HEADERS.sha256"
manifest.write_text(
    "".join(
        f"{hashlib.sha256(path.read_bytes()).hexdigest()}  {path.relative_to(destination).as_posix()}\n"
        for path in files
    ),
    encoding="utf-8",
)
print(f"Staged {len(files)} matching Pinned API-391 libplacebo headers: {destination}")
PY
APK="$(find "$MPV_BUILDER_DIR/app/build/outputs/apk" -type f -path '*/debug/*' -name '*arm64-v8a-debug*.apk' -print -quit)"
if [[ -z "$APK" ]]; then
  echo "Android MPVFlow runtime build finished but no arm64-v8a debug APK was found" >&2
  find "$MPV_BUILDER_DIR/app/build/outputs/apk" -maxdepth 5 -type f -print >&2 || true
  exit 1
fi

if [[ -n "${GITHUB_ENV:-}" ]]; then
  echo "MPVFLOW_RUNTIME_APK=$APK" >> "$GITHUB_ENV"
fi
echo "Built MPVFlow-only arm64 MPV runtime package: $APK"
