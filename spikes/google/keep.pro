# Firebase's component discovery, which ML Kit uses too, makes these by reflection. The libraries' own rules keep the class alone, and R8 as AGP 9
# sets it drops the constructor then: every call to ML Kit ends in a NullPointerException.
-keep class * implements com.google.firebase.components.ComponentRegistrar { <init>(); }

# So that a refusal says its name.
-keepnames class * extends java.lang.Throwable
