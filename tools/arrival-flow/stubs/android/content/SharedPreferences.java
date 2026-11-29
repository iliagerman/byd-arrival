package android.content;

import java.util.Set;

public interface SharedPreferences {
    String getString(String key,String fallback);
    int getInt(String key,int fallback);
    long getLong(String key,long fallback);
    boolean getBoolean(String key,boolean fallback);
    Set<String> getStringSet(String key,Set<String> fallback);
    boolean contains(String key);
    Editor edit();
    interface Editor {
        Editor putString(String key,String value);
        Editor putInt(String key,int value);
        Editor putLong(String key,long value);
        Editor putBoolean(String key,boolean value);
        Editor putStringSet(String key,Set<String> value);
        Editor remove(String key);
        void apply();
        boolean commit();
    }
}
