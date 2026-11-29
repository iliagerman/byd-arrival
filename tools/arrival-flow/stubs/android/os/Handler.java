package android.os;

public class Handler {
    public Handler(Looper looper) {}
    public boolean postDelayed(Runnable task,long millis) { throw new AssertionError("the arrival flow must not need a retry here"); }
}
