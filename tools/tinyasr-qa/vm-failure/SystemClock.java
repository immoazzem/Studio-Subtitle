package android.os;
public final class SystemClock {
  public static long elapsedRealtime(){ return System.nanoTime()/1000000L; }
  public static long uptimeMillis(){ return elapsedRealtime(); }
  public static long elapsedRealtimeNanos(){ return System.nanoTime(); }
}
