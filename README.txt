Nagham (نغم) - offline Android music player
package: com.instinct.nagham
version: 2.35 (versionCode 46)
signing cert SHA-256: 3269a0308e40a58bcf106c348d2254ff470926cab2153690d0e23ba2dd9601b2

This archive contains SOURCE ONLY. No keystore, no signing password.

Build (no Gradle needed; plain javac + d8 + aapt2 from build-tools 34.0.0, JDK 17):
  1. export JAVA_HOME=<jdk17>; export PATH=$JAVA_HOME/bin:<build-tools>/34.0.0:$PATH
  2. export ANDROID_JAR=<platforms>/android-34/android.jar
  3. export KS_FILE=/path/to/your.keystore KS_PASS=<your pass> KS_ALIAS=<your alias>
  4. ./build.sh    -> build/nagham-signed.apk

Artwork order per track: user-set cover, then the picture embedded in the file, then the
album art MediaStore already indexed, then folder.jpg / cover.jpg / AlbumArt.jpg next to
the file. When none of those exist the row shows a neutral placeholder (dark tile with a
dim note), never the app icon.

Nagham never starts playback by itself; opening the app restores the last queue paused.

The in-app updater reads the public release feed of github.com/SAMEHGOBA/nagham.
