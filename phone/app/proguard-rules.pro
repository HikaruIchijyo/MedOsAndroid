# Add project specific ProGuard rules here.
# You can control the set of applied configuration files using the
# proguardFiles setting in build.gradle.
#
# For more details, see
#   http://developer.android.com/guide/developing/tools/proguard.html

# If your project uses WebView with JS, uncomment the following
# and specify the fully qualified class name to the JavaScript interface
# class:
#-keepclassmembers class fqcn.of.javascript.interface.for.webview {
#   public *;
#}

# Uncomment this to preserve the line number information for
# debugging stack traces.
#-keepattributes SourceFile,LineNumberTable

# If you keep the line number information, uncomment this to
# hide the original source file name.
#-renamesourcefileattribute SourceFile

# Rhino-backed local formula evaluation (MdCalcFormulaEngine). Rhino compiles
# each bundled formula into JVM classes under org.mozilla.javascript.gen at
# runtime; those classes do not exist at build time, so R8 cannot see or rename
# them. The rest of Rhino's public surface is reached through script-level
# reflective dispatch, so keep its public members. This is scoped to Rhino only:
# no app-level reflection was found that needs broader model or Compose rules.
-keep class org.mozilla.javascript.gen.** { *; }
-keep class org.mozilla.javascript.** { public *; }

# Rhino 1.9.1 is compiled against desktop JDK 11 APIs that Android does not ship:
# java.beans (Java-bean interop) and jdk.dynalink (the optimizing compiler). The
# bundled formula engine runs in interpreter-only mode with a ClassShutter that
# denies every Java class, so neither family is reachable from bundled formulas.
# Allow these missing platform references so R8 can complete minification.
-dontwarn java.beans.**
-dontwarn jdk.dynalink.**
