package android.content;

/** Minimal JVM-only carrier. No dispatcher, Android parceling, or service lifecycle. */
public final class Intent {
    private final Context origin;
    private final Class<?> target;
    private String action;
    public Intent(Context origin, Class<?> target) { this.origin = origin; this.target = target; }
    public Intent setAction(String action) { this.action = action; return this; }
    public String getAction() { return action; }
    public Context qaOrigin() { return origin; }
    public Class<?> qaTarget() { return target; }
}
