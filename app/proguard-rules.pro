# Keep native methods
-keepclassmembers class * {
    native <methods>;
}

# kleb (issue 15): keep the undo-layer skeleton in minified builds. The package is
# unreferenced until the undo core (issue 17) lands, and R8 would otherwise strip
# it; NativeLoadProbe additionally needs its class and native member names intact
# for the JNI lookup that proves the packaged llama.cpp runtime loads on-device.
-keep class helium314.keyboard.latin.undo.** { *; }

# Keep classes that are used as a parameter type of methods that are also marked as keep
# to preserve changing those methods' signature.
-keep class helium314.keyboard.latin.dictionary.Dictionary
-keep class helium314.keyboard.latin.NgramContext
-keep class helium314.keyboard.latin.makedict.ProbabilityInfo

# after upgrading to gradle 8, stack traces contain "unknown source"
-keepattributes SourceFile,LineNumberTable
-dontobfuscate
