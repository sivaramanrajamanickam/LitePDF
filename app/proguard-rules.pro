# PDFium JNI bindings
-keep class io.legere.pdfiumandroid.** { *; }
# PdfBox-Android uses reflection for fonts/filters
-keep class com.tom_roush.** { *; }
-dontwarn com.tom_roush.**
-dontwarn org.bouncycastle.**
-dontwarn com.gemalto.jp2.**
# MuPDF (mupdf flavor only)
-keep class com.artifex.mupdf.fitz.** { *; }
-dontwarn com.artifex.mupdf.**
# qpdf JNI (optional)
-keep class app.litepdf.compress.Qpdf { *; }
