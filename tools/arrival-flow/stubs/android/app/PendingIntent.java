package android.app;

public class PendingIntent {
    public static final int FLAG_IMMUTABLE=1, FLAG_UPDATE_CURRENT=2;
    public static PendingIntent getActivity(android.content.Context c,int code,android.content.Intent intent,int flags) { return new PendingIntent(); }
    public static PendingIntent getService(android.content.Context c,int code,android.content.Intent intent,int flags) { return new PendingIntent(); }
}
