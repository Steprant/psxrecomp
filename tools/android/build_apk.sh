#!/usr/bin/env bash
# Build an arm64-v8a debug APK of a PSXRecomp title.
#
#   tools/android/build_apk.sh --title DIR --disc CUE_OR_CHD --out DIR
#                              [--ndk DIR] [--api N] [--jobs N] [--name NAME]
#                              [--app-id ID] [--label LABEL] [--version X.Y.Z]
#
# 1. generates the title's C from the disc on the host (tools/title.py generate),
# 2. cross-builds the runtime as libmain.so with the NDK (software renderer
#    default, launcher UI, netplay, rewind, Vulkan and OpenXR off),
# 3. stages libmain.so, libSDL3.so, libc++_shared.so and the runtime files,
# 4. assembles packaging/android with Gradle and copies the APK to --out.
# The disc itself is never packaged: the app asks for it at run time.
set -euo pipefail

ENGINE="$(cd "$(dirname "$0")/../.." && pwd)"
TITLE="" DISC="" OUT="" API=35 JOBS="$(nproc)" NAME="psxrecomp"
APP_ID="" LABEL="" VERSION="0.1.0"
NDK="${ANDROID_NDK_HOME:-${ANDROID_HOME:-}/ndk/28.2.13676358}"
while [ $# -gt 0 ]; do
    case "$1" in
        --title) TITLE="$2"; shift 2 ;;
        --disc)  DISC="$2"; shift 2 ;;
        --out)   OUT="$2"; shift 2 ;;
        --ndk)   NDK="$2"; shift 2 ;;
        --api)   API="$2"; shift 2 ;;
        --jobs)  JOBS="$2"; shift 2 ;;
        --name)  NAME="$2"; shift 2 ;;
        --app-id) APP_ID="$2"; shift 2 ;;
        --label) LABEL="$2"; shift 2 ;;
        --version) VERSION="$2"; shift 2 ;;
        *) echo "unknown argument: $1" >&2; exit 2 ;;
    esac
done
[ -n "$TITLE" ] && [ -n "$DISC" ] && [ -n "$OUT" ] || {
    echo "usage: $0 --title DIR --disc IMAGE --out DIR [--ndk DIR] [--api N] [--jobs N] [--name NAME]" >&2
    exit 2
}
[ -f "$NDK/build/cmake/android.toolchain.cmake" ] || { echo "NDK not found at $NDK" >&2; exit 1; }
TITLE="$(cd "$TITLE" && pwd)"
mkdir -p "$OUT"
OUT="$(cd "$OUT" && pwd)"
BUILD="$TITLE/build/android-arm64"

echo "== generate game code on the host"
python3 "$ENGINE/tools/title.py" generate --project-root "$TITLE" --disc "$DISC"

echo "== cross-build the runtime (API $API, arm64-v8a)"
cmake -S "$TITLE" -B "$BUILD" -G Ninja \
    -DCMAKE_TOOLCHAIN_FILE="$NDK/build/cmake/android.toolchain.cmake" \
    -DANDROID_ABI=arm64-v8a -DANDROID_PLATFORM="android-$API" -DANDROID_STL=c++_shared \
    -DCMAKE_BUILD_TYPE=Release \
    -DPSXRECOMP_ROOT="$ENGINE" -DPSX_BUILD_MODE=quick -DPSX_TITLE_MANIFEST=title.toml \
    -DPython3_EXECUTABLE="$(command -v python3)" \
    -DPSXRECOMP_HOST_C_COMPILER="$(command -v cc)" \
    -DPSXRECOMP_HOST_CXX_COMPILER="$(command -v c++)" \
    -DPSX_RECOMP_UI=OFF -DPSX_NETPLAY=OFF -DPSX_REWIND=OFF \
    -DPSX_ENABLE_VULKAN=OFF -DPSX_OPENXR=OFF -DBUILD_TESTING=OFF
cmake --build "$BUILD" --target psx-runtime --parallel "$JOBS"

echo "== stage native libraries and runtime files"
STAGE="$OUT/stage"
JNI="$STAGE/jniLibs/arm64-v8a"
DATA="$STAGE/assets/runtime"
rm -rf "$STAGE"
mkdir -p "$JNI" "$DATA"
find_one() {
    local found
    found="$(find "$1" -name "$2" -type f -not -path '*/CMakeFiles/*' | head -n 1)"
    [ -n "$found" ] || { echo "missing $2 under $1" >&2; exit 1; }
    printf '%s\n' "$found"
}
cp "$(find_one "$BUILD" libmain.so)" "$JNI/libmain.so"
cp "$(find_one "$BUILD/_deps" libSDL3.so)" "$JNI/libSDL3.so"
cp "$NDK/toolchains/llvm/prebuilt/linux-x86_64/sysroot/usr/lib/aarch64-linux-android/libc++_shared.so" \
   "$JNI/libc++_shared.so"
RUNTIME_DIR="$(dirname "$(find_one "$BUILD" libmain.so)")"
for item in game.toml bios mods assets keybinds.ini input.ini psx_game_version.txt; do
    [ -e "$RUNTIME_DIR/$item" ] && cp -R "$RUNTIME_DIR/$item" "$DATA/"
done
[ -f "$DATA/game.toml" ] || { echo "runtime files missing beside libmain.so" >&2; exit 1; }
SDL_SOURCE="$(sed -n 's/^FETCHCONTENT_SOURCE_DIR_SDL3:PATH=//p' "$BUILD/CMakeCache.txt")"
[ -n "$SDL_SOURCE" ] || SDL_SOURCE="$BUILD/_deps/sdl3-src"
SDL_JAVA="$SDL_SOURCE/android-project/app/src/main/java"
[ -d "$SDL_JAVA" ] || { echo "SDL Java sources not found at $SDL_JAVA" >&2; exit 1; }

echo "== assemble the debug APK"
(
    cd "$ENGINE/packaging/android"
    identity=()
    [ -n "$APP_ID" ] && identity+=("-PpsxApplicationId=$APP_ID")
    [ -n "$LABEL" ] && identity+=("-PpsxAppLabel=$LABEL")
    ./gradlew --no-daemon --stacktrace assembleDebug \
        -PpsxJniLibsDir="$STAGE/jniLibs" \
        -PpsxRuntimeAssetsDir="$STAGE/assets" \
        -PpsxSdlJavaDir="$SDL_JAVA" \
        -PpsxVersionName="$VERSION" \
        "${identity[@]}"
)
cp "$ENGINE/packaging/android/app/build/outputs/apk/debug/app-debug.apk" \
   "$OUT/$NAME-arm64-v8a-debug.apk"
echo "APK: $OUT/$NAME-arm64-v8a-debug.apk"
