# Keep native JNI entry points used by libjni_latinime.so
-keep class com.android.inputmethod.** {
    native <methods>;
}
-keep class helium314.keyboard.** {
    native <methods>;
}

# Keep classes that are used as parameter types in JNI methods.
-keep class helium314.keyboard.latin.dictionary.Dictionary
-keep class helium314.keyboard.latin.NgramContext
-keep class helium314.keyboard.latin.makedict.ProbabilityInfo
