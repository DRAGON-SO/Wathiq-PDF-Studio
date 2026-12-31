# WATHIQ PDF STUDIO - ProGuard / R8 Rules
-keepattributes *Annotation*
-keepclassmembers class * {
    @javax.inject.* <fields>;
    @javax.inject.* <init>(...);
}

# PDFium JNI: native methods are bound by class+method name, and the
# progress callback is looked up from C++ via GetMethodID("onProgress").
# R8 must not rename either, or merge/scanner creation breaks only in
# release builds.
-keepclasseswithmembernames class * {
    native <methods>;
}
-keepclassmembers class com.wathiq.pdfstudio.core.pdfium.PdfiumProgressCallback {
    boolean onProgress(int, int);
}
