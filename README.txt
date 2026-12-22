Nagham (نغم) - offline Android music player
package: com.instinct.nagham
version: 2.38 (versionCode 49)
signing cert SHA-256: 3269a0308e40a58bcf106c348d2254ff470926cab2153690d0e23ba2dd1601b2

This archive contains SOURCE ONLY. No keystore, no signing password.

Build (no Gradle needed; plain javac + d8 + aapt2 from build-tools 34.0.0, JDK 17):
  1. export JAVA_HOME=<jdk17>; export PATH=$JAVA_HOME/bin:<build-tools>/34.0.0:$PATH
  2. export ANDROID_JAR=<platforms>/android-34/android.jar
  3. export KS_FILE=/path/to/your.keystore KS_PASS=<your pass> KS_ALIAS=<your alias>
  4. ./build.sh    -> build/nagham-signed.apk

Playback rule in this build:
- A_RESTORE sets the queue, the index and the saved second only. It creates no MediaPlayer,
  activates no MediaSession and publishes no playback state (STATE_NONE).
- The service returns START_NOT_STICKY, so the system never resurrects it on its own.
- toggle() builds the player the first time the user presses play, and only then is a session
  activated and audio focus requested.
- playIndex(i, pushHistory, startPlaying=false) is only reachable from the restore path.

The in-app updater reads the public release feed of github.com/SAMEHGOBA/nagham.
