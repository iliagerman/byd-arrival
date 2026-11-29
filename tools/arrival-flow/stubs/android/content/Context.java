package android.content;

import java.io.File;

/** Implemented by the test. */
public abstract class Context {
    public abstract Context getApplicationContext();
    public abstract SharedPreferences getSharedPreferences(String name,int mode);
    public abstract <T> T getSystemService(Class<T> type);
    public abstract File getExternalFilesDir(String type);
    public abstract android.content.res.AssetManager getAssets();
    public abstract boolean stopService(Intent intent);
}
