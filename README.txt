Nagham (نغم) - offline Android music player
package: com.instinct.nagham
version: 2.41 (versionCode 52)
signing cert SHA-256: 3269a0308e40a58bcf106c348d2254ff470926cab2153690d0e23ba2dd1601b2

This archive contains SOURCE ONLY. No keystore, no signing password, no password file.

Build (no Gradle needed; plain javac + d8 + aapt2 from build-tools 34.0.0, JDK 17):
  1. export JAVA_HOME=<jdk17>; export PATH=$JAVA_HOME/bin:<build-tools>/34.0.0:$PATH
  2. export ANDROID_JAR=<platforms>/android-34/android.jar
  3. export KS_FILE=/path/to/your.keystore KS_PASS=<your pass> KS_ALIAS=<your alias>
  4. ./build.sh    -> build/nagham-signed.apk

Player page in this build:
- "Aa" in the header cycles the lyric zoom (normal / larger / largest), animated over 220 ms;
  pinch and double-tap do the same. The cover shrinks and rises while the words grow.
- The volume pill shows the level (e.g. 64٪); pressing it opens the fader and hides the pill so
  the level is only shown once, and it returns when the fader closes.

The in-app updater reads the public release feed of github.com/SAMEHGOBA/nagham.
