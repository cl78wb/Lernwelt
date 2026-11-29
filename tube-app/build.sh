#!/usr/bin/env bash
# Baut Tube+ ohne Gradle: aapt2 -> javac -> dx -> zipalign -> apksigner
# Benötigt: apt install android-sdk dalvik-exchange  und ein android.jar (API 34/35)
#   ANDROID_JAR=/pfad/zu/android.jar ./build.sh
set -euo pipefail
cd "$(dirname "$0")"
ANDROID_JAR="${ANDROID_JAR:?ANDROID_JAR setzen (z. B. android-all-15 von Robolectric oder platforms/android-34/android.jar)}"
B=build; rm -rf "$B"; mkdir -p "$B"/{res,gen,classes,dex}

aapt2 compile --dir res -o "$B/res/res.zip"
aapt2 link -I "$ANDROID_JAR" --manifest AndroidManifest.xml -A assets \
  --java "$B/gen" -o "$B/unsigned.apk" "$B/res/res.zip" --auto-add-overlay

javac -nowarn -Xlint:-options --release 8 -encoding UTF-8 -classpath "$ANDROID_JAR" \
  -d "$B/classes" $(find src "$B/gen" -name '*.java')
dalvik-exchange --dex --min-sdk-version=26 --output="$B/dex/classes.dex" "$B/classes"
(cd "$B/dex" && zip -q ../unsigned.apk classes.dex)

zipalign -f -p 4 "$B/unsigned.apk" "$B/aligned.apk"
KS="${KEYSTORE:-tubeplus.keystore}"
if [ ! -f "$KS" ]; then
  keytool -genkeypair -keystore "$KS" -storepass tubeplus -keypass tubeplus -alias tubeplus \
    -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=TubePlus" >/dev/null 2>&1
fi
apksigner sign --ks "$KS" --ks-pass pass:tubeplus --key-pass pass:tubeplus --out TubePlus.apk "$B/aligned.apk"
apksigner verify TubePlus.apk && echo "Fertig: $(pwd)/TubePlus.apk"
