set -eu
B="$ANDROID_HOME/build-tools/36.0.0"
J="$ANDROID_HOME/platforms/android-35/android.jar"
mkdir -p build
javac -source 8 -target 8 -classpath "$J" -d build Main.java
"$B/d8" --min-api 28 --lib "$J" --output build build/local/haru/book/*.class
"$B/aapt2" link -I "$J" --manifest AndroidManifest.xml -A assets -o build/base.apk
(cd build; zip -q base.apk classes.dex)
"$B/zipalign" -f 4 build/base.apk build/align.apk
test -f debug.jks || keytool -genkeypair -keystore debug.jks -alias debug -keyalg RSA -keysize 2048 -validity 10000 -storepass android -keypass android -dname CN=Haru
"$B/apksigner" sign --ks debug.jks --ks-pass pass:android --out Haru.apk build/align.apk
"$B/apksigner" verify Haru.apk
wc -c Haru.apk
