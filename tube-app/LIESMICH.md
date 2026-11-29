# Tube+ – YouTube wie in Brave, als Android-App

Funktionen (nachgebaut nach Brave):
- **Werbeblocker**: blockiert Werbe-/Tracking-Server, blendet Werbebanner aus, überspringt Video-Werbung automatisch
- **Hintergrund-Wiedergabe**: Ton läuft weiter bei ausgeschaltetem Bildschirm oder in anderen Apps
- **Medien-Benachrichtigung + Sperrbildschirm-Steuerung**: Pause/Play, −10 s, Weiter, Stopp
- **Bild-im-Bild**: Video im Vollbild + Home-Taste → kleines schwebendes Fenster
- **Download**: roter ⬇-Knopf auf jeder Videoseite → Video (360p bis 1080p, MP4) oder nur Audio (M4A); gespeichert unter `Download/Tube+`
- YouTube-Links aus anderen Apps („Teilen“ / „Öffnen mit“) öffnen direkt in Tube+

## Installation
`TubePlus.apk` aufs Handy laden, öffnen, „Installation aus unbekannten Quellen“ erlauben. Android 8.0 oder neuer.

## Selbst bauen (ohne Gradle)
    sudo apt install android-sdk dalvik-exchange
    ANDROID_JAR=/pfad/zu/android.jar ./build.sh
Als `android.jar` eignet sich `platforms/android-33/android.jar` aus dem Android-SDK
oder `android-all-13-robolectric-9030017.jar` von Maven Central.
