# The native search kernel is found from C by these names (native/vaultkit_jni.c),
# so the code shrinker must leave them as they are.
-keepclasseswithmembernames class com.swedishfrenchpress.felt.vaultkit.NativeKernel {
    native <methods>;
}
