# Keep kotlinx.serialization serializers
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.fraggelabs.podde.**$$serializer { *; }
-keepclassmembers class com.fraggelabs.podde.** {
    *** Companion;
}
-keepclasseswithmembers class com.fraggelabs.podde.** {
    kotlinx.serialization.KSerializer serializer(...);
}
