package app.meedow.stt.dictation;


public final class TargetKey {

    public final String packageName;
    public final int windowId;
    /** {@code AccessibilityNodeInfo.getUniqueId()} on API 33+, otherwise null. */
    public final String nodeId;
    /** {@code getViewIdResourceName()}, or null when the app does not report one. */
    public final String fieldId;
    public final String className;

    private TargetKey(String packageName, int windowId, String nodeId, String fieldId,
                      String className) {
        this.packageName = packageName;
        this.windowId = windowId;
        this.nodeId = nodeId;
        this.fieldId = fieldId;
        this.className = className;
    }

    /** Legacy form for tests and callers that have no node-level unique id. */
    public static TargetKey of(String packageName, int windowId, String fieldId, String className) {
        return of(packageName, windowId, null, fieldId, className);
    }

    public static TargetKey of(String packageName, int windowId, String nodeId, String fieldId,
                               String className) {
        return new TargetKey(packageName, windowId, nodeId, fieldId, className);
    }

    /** True when both describe the same field in the same window of the same app. */
    public boolean isSameField(TargetKey other) {
        if (other == null) return false;
        return windowId == other.windowId
                && equals(packageName, other.packageName)
                && equals(nodeId, other.nodeId)
                && equals(fieldId, other.fieldId)
                && equals(className, other.className);
    }

    /** True when both are in the same app, whatever field or window. */
    public boolean isSameApp(TargetKey other) {
        return other != null && equals(packageName, other.packageName);
    }

    /**
     * True when this key carries no strong field-level identity, so {@link #isSameField} is
     * only as strong as package plus window. The service treats such a key as weaker and
     * requires the node itself to still be the focused editable field.
     */
    public boolean isWeak() {
        return (nodeId == null || nodeId.isEmpty()) && (fieldId == null || fieldId.isEmpty());
    }

    private static boolean equals(String left, String right) {
        return left == null ? right == null : left.equals(right);
    }

    @Override
    public String toString() {
        // Never carries field content: only identity, and only for a local diagnostic.
        return "TargetKey{" + packageName + ", window " + windowId + "}";
    }
}
