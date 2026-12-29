# WATHIQ PDF STUDIO - ProGuard / R8 Rules
-keepattributes *Annotation*
-keepclassmembers class * {
    @javax.inject.* <fields>;
    @javax.inject.* <init>(...);
}
