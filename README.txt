Nagham (نغم) - offline Android music player
package: com.instinct.nagham
version: 2.34 (versionCode 45)
signing cert SHA-256: 3269a0308e40a58bcf106c348d2254ff470926cab2153690d0e23ba2dd9601b2

This archive contains SOURCE ONLY. No keystore, no signing password.

Build (no Gradle needed; plain javac + d8 + aapt2 from build-tools 34.0.0, JDK 17):
  1. export JAVA_HOME=<jdk17>; export PATH=$JAVA_HOME/bin:<build-tools>/34.0.0:$PATH
  2. export ANDROID_JAR=<platforms>/android-34/android.jar
  3. export KS_FILE=/path/to/your.keystore KS_PASS=<your pass> KS_ALIAS=<your alias>
  4. ./build.sh    -> build/nagham-signed.apk

To install over an existing Nagham install you must sign with the same key as the
cert SHA-256 above; a different key cannot update in place.

Product rule kept in the code: Nagham never starts playback by itself. Opening the
app restores the last queue paused at the last position; playback only starts from
a user action. There is no setting that changes this.

The in-app updater reads the public release feed of github.com/SAMEHGOBA/nagham.
A release only offers itself to builds with a LOWER versionCode, so the release
body must carry a "versionCode: N" line higher than the build that should update.
