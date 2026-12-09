# Add project specific ProGuard rules here.
# You can control the set of applied configuration files using the
# proguardFiles setting in build.gradle.
#
# For more details, see
#   http://developer.android.com/guide/developing/tools/proguard.html

-keepattributes Signature,RuntimeVisibleAnnotations,AnnotationDefault,SourceFile,LineNumberTable
-keep class kotlin.Metadata { *; }

-keepclassmembers class * extends java.lang.Enum {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}

-keep class com.arslan.resqlink.AppTheme { *; }
-keep class com.arslan.resqlink.UserRole { *; }
-keep class com.arslan.resqlink.UserProfile { *; }
-keep class com.arslan.resqlink.EmergencyContact { *; }
-keep class com.arslan.resqlink.IncidentStatus { *; }
-keep class com.arslan.resqlink.IncidentReport { *; }
-keep class com.arslan.resqlink.OnboardingGuideCard { *; }

-renamesourcefileattribute SourceFile