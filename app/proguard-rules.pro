# kotlinx.serialization keeps its generated serializers via the plugin; these cover reflection lookups.
-keepattributes *Annotation*, InnerClasses
-keep,includedescriptorclasses class com.example.studentplanner.**$$serializer { *; }
-keepclassmembers class com.example.studentplanner.** { *** Companion; }
-keepclasseswithmembers class com.example.studentplanner.** { kotlinx.serialization.KSerializer serializer(...); }
