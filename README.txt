Nagham (نغم) - offline Android music player
package: com.instinct.nagham
version: 2.37 (versionCode 48)
signing cert SHA-256: 3269a0308e40a58bcf106c348d2254ff470926cab2153690d0e23ba2dd9601b2

This archive contains SOURCE ONLY. No keystore, no signing password.

Build (no Gradle needed; plain javac + d8 + aapt2 from build-tools 34.0.0, JDK 17):
  1. export JAVA_HOME=<jdk17>; export PATH=$JAVA_HOME/bin:<build-tools>/34.0.0:$PATH
  2. export ANDROID_JAR=<platforms>/android-34/android.jar
  3. export KS_FILE=/path/to/your.keystore KS_PASS=<your pass> KS_ALIAS=<your alias>
  4. ./build.sh    -> build/nagham-signed.apk

Playback rule in this build:
- A restored queue is prepared and paused at the saved second with restoredPaused = true.
- While restoredPaused is true the MediaSession is NOT active and publishes STATE_NONE, so no
  transport is advertised to the system and no play command can be honoured (onPlay returns early).
- Audio focus is only requested when a track is started by a user action.
- playIndex(i, pushHistory, startPlaying=false) is the only non-playing entry, used by the restore.

The in-app updater reads the public release feed of github.com/SAMEHGOBA/nagham.
