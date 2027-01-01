# SPDX-License-Identifier: AGPL-3.0-or-later
# The minimum R8 must not rename or drop. Everything else is fair game;
# library consumer rules (Compose, lifecycle) cover their own internals.

# Found by name in EngineFactory, constructed by reflection.
-keep class app.concat.editor.engine.NativeEngineBridge { <init>(android.content.Context); }

# JNI entry points: the native names are the contract (concat-mobile/src/jni.rs).
-keep class app.concat.editor.ConcatNative { native <methods>; }
-keepclasseswithmembernames class * { native <methods>; }

# UniFFI bindings call the engine through JNA by name and field layout.
-keep class uniffi.** { *; }
-keep class com.sun.jna.** { *; }
-dontwarn com.sun.jna.**
