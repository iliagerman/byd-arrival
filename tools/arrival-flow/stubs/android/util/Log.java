package android.util;

public class Log {
    public static int w(String tag,String message) { throw new AssertionError(message); }
    public static int w(String tag,String message,Throwable error) { throw new AssertionError(message,error); }
}
