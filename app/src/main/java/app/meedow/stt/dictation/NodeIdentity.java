package app.meedow.stt.dictation;

import android.view.accessibility.AccessibilityNodeInfo;

/**
 * API 33+ node identity, isolated so pre-33 devices never resolve {@code getUniqueId()}.
 */
final class NodeIdentity {

    private NodeIdentity() {
    }

    static String uniqueId(AccessibilityNodeInfo node) {
        if (node == null) return null;
        return node.getUniqueId();
    }
}
