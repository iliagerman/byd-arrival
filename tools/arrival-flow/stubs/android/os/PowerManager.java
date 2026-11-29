package android.os;

public class PowerManager {
    public static final int PARTIAL_WAKE_LOCK=1;
    public WakeLock newWakeLock(int flags,String tag) { return new WakeLock(); }
    public class WakeLock {
        public void acquire(long millis) {}
        public boolean isHeld() { return false; }
        public void release() {}
    }
}
