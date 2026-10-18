# Room, Compose, Koin and DataStore provide their own consumer R8 rules.
# Add narrowly scoped rules here only when a release verification requires them.
# Tesseract4Android ships no consumer rules; its native code reads and writes Java fields by name.
-keep class com.googlecode.tesseract.android.** { *; }
-keep class com.googlecode.leptonica.android.** { *; }
