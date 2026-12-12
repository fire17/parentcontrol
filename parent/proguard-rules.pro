# Code shrinking is OPT-IN (-Pshrink, the "-small" trial build). Used by BOTH apps (kid points here too).
# Neither iroh-android 1.1.0 nor jna 5.15.0 ships consumer rules (checked: no proguard.txt in either AAR,
# none in iroh-1.1.0.jar), so every rule below was derived from the bytecode (javap of iroh-1.1.0.jar).
# b-small 2026-12-03.

# --- iroh / UniFFI generated bindings (computer.iroh, 404 classes in iroh-1.1.0.jar) ---
# UniffiLib and IntegrityCheckingUniffiLib call Native.register(Class, "iroh_ffi"): JNA "direct mapping"
# binds every `native` method to the .so symbol of the SAME NAME (413 native methods, uniffi_iroh_ffi_*),
# so their names must never change. 37 Structure subclasses (RustBuffer, UniffiRustCallStatus,
# UniffiForeignFuture*, UniffiVTableCallbackInterface*, ...) are read and written by JNA through
# reflection, by the field names listed in their @Structure.FieldOrder annotation, and created with
# their no-argument constructors; 26 Callback interfaces are called from native code through the one
# method JNA finds by reflection. Native code also writes those fields, which R8 cannot see, so they must
# not be optimized either. Kept whole: the bindings are only ~0.3 MB of dex.
-keep class computer.iroh.** { *; }
-keep interface computer.iroh.** { *; }

# --- JNA (com.sun.jna, ~0.1 MB of dex) ---
# libjnidispatch.so looks up JNA's own classes, fields and methods by name through JNI (FindClass /
# GetMethodID / GetFieldID: com/sun/jna/Pointer, Structure, Native, CallbackReference, ...), and JNA uses
# reflection on itself and on the user's Structure / Callback / Library types. Same as JNA's own Android
# advice: keep the package whole.
-keep class com.sun.jna.** { *; }
-keep interface com.sun.jna.** { *; }
-keepclassmembers class * extends com.sun.jna.Structure { *; }
-keepclassmembers class * implements com.sun.jna.Callback { *; }
-keepclassmembers class * implements com.sun.jna.Library { *; }
# @Structure.FieldOrder is read at run time; Signature/InnerClasses for the generic and nested types.
-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod,Exceptions

# JNA's Native.getComponentID/getWindowID reference java.awt (desktop only, never on Android; JNA itself
# guards them with GraphicsEnvironment.isHeadless checks that are never reached on Android).
-dontwarn java.awt.**

# --- Our enums on the wire ---
# Mode, Enforce, AnchorSource, OptsSupport, Notice, RulesSupport, RulesNotice, ... are written with .name and
# read back with entries.firstOrNull { it.name == s } (core Policy.fromWire, kid LocalOverride/HomeEnforce/
# RulesWiring, parent VaultCodec/KidOpts/QuickGate). R8 keeps Enum.name() correct on its own; this rule only
# makes it independent of R8's enum unboxing and keeps the constants named as in the source (stored data
# written by the normal build must read back the same in the small build and vice versa).
-keepclassmembers enum com.fire17.parentcontrol.** {
    <fields>;
    public static **[] values();
    public static ** valueOf(java.lang.String);
}

# --- Crash reports from the trial ---
# Keep line numbers (file names hidden) so a stack trace from the phone can be mapped back with the kept
# mapping.txt (retrace). Costs a few KB.
-keepattributes LineNumberTable
-renamesourcefileattribute SourceFile
