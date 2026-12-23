# NexPlay Release R8 / ProGuard Hardening Rules (AGP 9.3+)

# Flatten & obfuscate internal package names so casual decompilers only see 'o.a', 'o.b', etc.
-repackageclasses 'o'
-allowaccessmodification
-overloadaggressively

# Strip verbose/debug/info logs from release APK
-assumenosideeffects class android.util.Log {
    public static boolean isLoggable(java.lang.String, int);
    public static int v(...);
    public static int d(...);
    public static int i(...);
    public static int w(...);
}

# AGP 9 requires explicit constructor keep on reflection-instantiated manifest classes
-keep class com.dotwave.music.OttApp {
    public <init>();
}
-keep class com.dotwave.music.ui.SplashActivity {
    public <init>();
}
-keep class com.dotwave.music.ui.MainActivity {
    public <init>();
}
-keep class com.dotwave.music.ui.DetailActivity {
    public <init>();
}
-keep class com.dotwave.music.player.PlayerActivity {
    public <init>();
}
-keep class com.dotwave.music.player.ShortPlayerActivity {
    public <init>();
}
-keep class com.dotwave.music.ui.WebViewActivity {
    public <init>();
}

# Keep Fragment classes and constructors referenced by FragmentManager / XML
-keep class * extends androidx.fragment.app.Fragment {
    public <init>(...);
}

# Keep ViewBinding inflate/bind reflection helpers
-keepclassmembers class * implements androidx.viewbinding.ViewBinding {
    public static *** inflate(...);
    public static *** bind(...);
}

# Keep Serializable extras passed between Activities in Intents
-keepnames class * implements java.io.Serializable
-keepclassmembers class * implements java.io.Serializable {
    static final long serialVersionUID;
    private static final java.io.ObjectStreamField[] serialPersistentFields;
    !static !transient <fields>;
    private void writeObject(java.io.ObjectOutputStream);
    private void readObject(java.io.ObjectInputStream);
    java.lang.Object writeReplace();
    java.lang.Object readResolve();
}
-keep class com.dotwave.music.data.Movie { *; }
-keep class com.dotwave.music.data.SubtitleTrack { *; }
-keep class com.dotwave.music.data.AudioTrackOption { *; }
-keep class com.dotwave.music.data.SeasonInfo { *; }
-keep class com.dotwave.music.data.EpisodeItem { *; }
-keep class com.dotwave.music.data.ServerLink { *; }
-keep class com.dotwave.music.download.DownloadQualityOption { *; }
-keep class com.dotwave.music.music.MusicTrack { *; }
-keep class com.dotwave.music.music.MusicCollection { *; }
-keep class com.dotwave.music.music.MusicPlayerActivity {
    public <init>();
}
-keep class com.dotwave.music.music.MusicPlaybackService {
    public <init>();
}

# NewPipeExtractor & Rhino JS engine rules
-keep class org.schabi.newpipe.** { *; }
-keep class org.mozilla.javascript.** { *; }
-dontwarn org.mozilla.javascript.**
-dontwarn org.schabi.newpipe.**
-dontwarn com.grack.nanojson.**

# Keep Room entities & DAOs generated code
-keep class * extends androidx.room.RoomDatabase {
    public <init>();
}
-keep @androidx.room.Entity class * { *; }
-keep @androidx.room.Dao interface * { *; }

# Suppress benign third-party R8 missing-annotation warnings (OpenCSV / OkHttp / Okio)
-dontwarn okio.**
-dontwarn okhttp3.**
-dontwarn javax.annotation.**
-dontwarn org.codehaus.mojo.**
-dontwarn org.apache.commons.**
-dontwarn com.opencsv.**
