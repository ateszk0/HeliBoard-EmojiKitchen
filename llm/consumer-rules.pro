# the native code looks these up by name, the shrinker can't see that
-keep class helium314.keyboard.llm.LlamaNative { *; }
-keep class helium314.keyboard.llm.WhisperNative { *; }
-keep interface helium314.keyboard.llm.TextListener { *; }
-keepclassmembers class * implements helium314.keyboard.llm.TextListener {
    boolean onText(byte[]);
}
