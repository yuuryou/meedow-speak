package app.meedow.stt.dictation;

import android.view.accessibility.AccessibilityNodeInfo;


public final class DictationTarget {

    InlineDraft draft;
    final AccessibilityNodeInfo node;
    final TargetKey key;
    final InputSessionKey inputKey;
    final DeliveryGuard.SelectionPolicy selectionPolicy;
    final int selectionStart;
    final int selectionEnd;

    DictationTarget(AccessibilityNodeInfo node, TargetKey key, InputSessionKey inputKey,
                    DeliveryGuard.SelectionPolicy selectionPolicy, int selectionStart,
                    int selectionEnd) {
        this.node = node;
        this.key = key;
        this.inputKey = inputKey;
        this.selectionPolicy = selectionPolicy;
        this.selectionStart = selectionStart;
        this.selectionEnd = selectionEnd;
    }

    /** Identity of the captured field. Never carries field content. */
    public TargetKey key() {
        return key;
    }
}
