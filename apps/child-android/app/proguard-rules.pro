# kotlinx.serialization keeps generated serializers.
-keepattributes *Annotation*, InnerClasses
-keep,includedescriptorclasses class com.familyguard.child.**$$serializer { *; }
-keepclassmembers class com.familyguard.child.** { *** Companion; }
-keepclasseswithmembers class com.familyguard.child.** { kotlinx.serialization.KSerializer serializer(...); }
