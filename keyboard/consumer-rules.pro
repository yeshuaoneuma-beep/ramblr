# Keep native JNI entry points used by libjni_latinime.so
-keep class com.android.inputmethod.** {
    native <methods>;
}
-keep class helium314.keyboard.** {
    native <methods>;
}

# Explicit full-class keeps for the 5 LatinIME JNI classes registered via JNI_OnLoad /
# RegisterNatives and read via GetFieldID in libjni_latinime.so.
-keep class com.android.inputmethod.latin.BinaryDictionary { *; }
-keep class com.android.inputmethod.latin.utils.BinaryDictionaryUtils { *; }
-keep class com.android.inputmethod.latin.DicTraverseSession { *; }
-keep class com.android.inputmethod.keyboard.ProximityInfo { *; }
-keep class com.android.inputmethod.latin.utils.WordInputEventForPersonalization { *; }

# Keep classes that are used as parameter types in JNI methods.
-keep class helium314.keyboard.latin.dictionary.Dictionary
-keep class helium314.keyboard.latin.NgramContext
-keep class helium314.keyboard.latin.makedict.ProbabilityInfo

# Keep XML-inflated custom keyboard panel views so R8 never strips constructors.
-keep class com.yeshua.rhemacadence.keyboard.KeyboardAiPanelView {
    public <init>(android.content.Context);
    public <init>(android.content.Context, android.util.AttributeSet);
    public <init>(android.content.Context, android.util.AttributeSet, int);
}
