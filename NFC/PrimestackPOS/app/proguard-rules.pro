# ── PRIMESTACK POS — ProGuard/R8 rules ─────────────────────────────────────────

# ACS Smart Card SDK — called via JNI and reflection; must not be stripped/renamed.
-keep class com.acs.smartcard.** { *; }
-keepclassmembers class com.acs.smartcard.** { *; }
-dontwarn com.acs.smartcard.**

# Keep application classes (Activities are referenced from the manifest).
-keep class com.primestack.pos.** { *; }

# Keep line numbers for readable crash reports; hide the original source name.
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile
