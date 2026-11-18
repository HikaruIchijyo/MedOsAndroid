# Keep useful crash traces after obfuscation.
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# The app reads its bundled SQLite file through Android's framework SQLiteDatabase and
# uses Jetpack Compose, both of which ship their own consumer rules. No reflection,
# serialization or custom JNI libraries are used, so no broad -keep rules are needed
# here. Keep this file minimal so R8 can shrink aggressively.
