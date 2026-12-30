#!/bin/sh
# Build a "player kit": one Unity player that an APK carries besides its own, loaded at launch by the
# game's Unity version (one APK for every Valheim version; docs/TODO.md, "Один APK с двумя плеерами").
#
# A kit holds what differs between two Unity players:
#   classes.dex   Unity's Java side (unity-classes.jar) and our NativeUnityActivity compiled against it.
#                 The activity implements Unity's interfaces and Unity's native code reads its player
#                 field by type, so both must come from the same class loader (PlayerKits, in the app).
#   lib/          libmain.so and libunity.so. Loaded through that class loader's library path, so
#                 libmain's dlopen("libunity.so") finds the kit's, not the APK's.
#   bin/Data/     the player's own data files (the launcher puts them in the data archive).
#   Managed/      the engine assemblies the player runs with (the launcher's managed overrides).
# PlayFab Party (libparty.so, playfab-party.jar) is the same for both players and stays in the APK.
#
# usage: build_player_kit.sh <prepared-dir> <unity-version> <out-root>
#   <prepared-dir>   unity/prepared-legacy (or unity/prepared): what prepare_unity_module.sh made
#   <unity-version>  the player's Unity version, e.g. 6000.0.75f1: the kit's folder name
#   <out-root>       receives <unity-version>/ (unity/prepared-kits/unity_kits: the current flavor's
#                    assets/unity_kits, see unity/build.gradle)
# environment:
#   ANDROID_JAR  platforms/android-35/android.jar of the Android SDK
#   D8           the SDK's d8 command (build-tools/<version>/d8, d8.bat on Windows)
#   JAVAC        a JDK 17+ javac (Android Studio's jbr/bin/javac)
#   PATHSEP      class path separator for javac: ":" (default), ";" for a Windows javac
set -e
PATHSEP=${PATHSEP:-:}
USAGE="usage: build_player_kit.sh <prepared-dir> <unity-version> <out-root>"
PREPARED=${1:?$USAGE}
VERSION=${2:?$USAGE}
OUT_ROOT=${3:?$USAGE}
: "${ANDROID_JAR:?set ANDROID_JAR to the SDK's android.jar}"
: "${D8:?set D8 to the SDK's d8}"
: "${JAVAC:?set JAVAC to a JDK 17+ javac}"
HERE=$(cd "$(dirname "$0")" && pwd)
SRC="$HERE/../../unity/src/main/java"
JAR="$PREPARED/libs/unity-classes.jar"
[ -f "$JAR" ] || { echo "no $JAR" >&2; exit 1; }
OUT="$OUT_ROOT/$VERSION"
WORK="$OUT_ROOT/.work-$VERSION"
rm -rf "$OUT" "$WORK"
mkdir -p "$OUT/lib" "$WORK/classes" "$WORK/activity"

# The activity against this player's classes. BackgroundRunService comes along through the source path
# only to resolve: the APK has it, and the kit's loader asks the APK for everything it does not own.
"$JAVAC" --release 17 -nowarn -encoding UTF-8 -d "$WORK/classes" \
    -cp "$ANDROID_JAR$PATHSEP$JAR" -sourcepath "$SRC" \
    "$SRC/com/valdroid/nativeunity/NativeUnityActivity.java"
"$D8" --release --min-api 30 --lib "$ANDROID_JAR" --classpath "$WORK/classes" --output "$OUT" \
    "$WORK/classes/com/valdroid/nativeunity/NativeUnityActivity"*.class "$JAR"
[ -f "$OUT/classes.dex" ] || { echo "d8 made no classes.dex" >&2; exit 1; }

cp "$PREPARED/jniLibs/arm64-v8a/libmain.so" "$PREPARED/jniLibs/arm64-v8a/libunity.so" "$OUT/lib/"
cp -r "$PREPARED/assets/bin" "$OUT/bin"
cp -r "$PREPARED/assets/valdroid_native/Managed" "$OUT/Managed"
echo "$VERSION" > "$OUT/kit.txt"
rm -rf "$WORK"
echo "built $OUT"
