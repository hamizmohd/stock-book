# Keep rules for the release build (R8).

# PdfBox (reading bank statement PDFs) finds fonts, filters and encodings by class and resource name.
-keep class com.tom_roush.** { *; }
-dontwarn com.tom_roush.**
# Optional parts of PdfBox that are not shipped (certificate encryption, JPEG 2000, desktop Java).
-dontwarn org.bouncycastle.**
-dontwarn com.gemalto.jp2.**
-dontwarn javax.xml.bind.**
-dontwarn java.awt.**
-dontwarn javax.imageio.**

# Every renamed class goes into one unnamed package, so a decompiled copy doesn't show how the app is laid out.
-repackageclasses
-allowaccessmodification

# Keep file names and line numbers so the saved crash report (last_crash.txt) can be read.
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile
