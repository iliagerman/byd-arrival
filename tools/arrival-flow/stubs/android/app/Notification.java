package android.app;

public class Notification {
    public static class Builder {
        public Builder(android.content.Context c,String channel) {}
        public Builder setSmallIcon(int icon) { return this; }
        public Builder setContentTitle(CharSequence text) { return this; }
        public Builder setContentText(CharSequence text) { return this; }
        public Builder setContentIntent(PendingIntent intent) { return this; }
        public Builder setOngoing(boolean ongoing) { return this; }
        public Builder addAction(Action action) { return this; }
        public Notification build() { return new Notification(); }
    }
    public static class Action {
        public static class Builder {
            public Builder(Object icon,CharSequence title,PendingIntent intent) {}
            public Action build() { return new Action(); }
        }
    }
}
