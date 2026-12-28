package app.meedow.stt.dictation;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;


public final class FieldGuard {

    /** Why a field may or may not receive dictated text. */
    public enum Verdict {
        /** Insertion is allowed. */
        ELIGIBLE,
        /** The node is not an editable text field. */
        NOT_EDITABLE,
        /** Password, visible password, web password, or numeric password (PIN). */
        PASSWORD,
        /** Numeric-only input: PIN pads, amounts, codes. */
        NUMERIC,
        /** Phone-number input. */
        PHONE,
        /** The foreground app is a banking, payment or password-manager app. */
        PROTECTED_APP
    }

    // Mirrors android.text.InputType, read from the platform android.jar rather than
    // remembered, so the rule cannot drift from the framework. Declared here rather than
    // imported so it can be unit tested on a plain JVM without loading Android classes.
    private static final int MASK_CLASS = 0x0000000f;
    private static final int MASK_VARIATION = 0x00000ff0;
    private static final int CLASS_TEXT = 0x00000001;
    private static final int CLASS_NUMBER = 0x00000002;
    private static final int CLASS_PHONE = 0x00000003;
    private static final int TEXT_VARIATION_PASSWORD = 0x00000080;
    private static final int TEXT_VARIATION_VISIBLE_PASSWORD = 0x00000090;
    private static final int TEXT_VARIATION_WEB_PASSWORD = 0x000000e0;
    private static final int NUMBER_VARIATION_PASSWORD = 0x00000010;

    /**
     * Package names this app refuses outright. Only names that are widely published are
     * listed; the token match below is what covers the long tail.
     */
    private static final Set<String> PROTECTED_PACKAGES = Collections.unmodifiableSet(
            new HashSet<>(Arrays.asList(
                    // Password managers and authenticator vaults.
                    "com.onepassword.android",
                    "com.lastpass.lpandroid",
                    "com.bitwarden.android",
                    "com.dashlane",
                    "com.keepersecurity.passwordmanager",
                    "com.google.android.apps.passwordmanager",
                    "com.samsung.android.samsungpass",
                    "com.microsoft.authenticator",
                    "com.google.android.apps.authenticator2",
                    // Payments and wallets.
                    "com.paypal.android.p2pmobile",
                    "com.squareup.cash",
                    "com.venmo",
                    "com.google.android.apps.walletnfcrel",
                    "com.samsung.android.spay",
                    // Major banks.
                    "com.chase.sig.android",
                    "com.bankofamerica.cashpro",
                    "com.wf.wellsfargomobile",
                    "com.citi.citimobile",
                    "com.usbank.mobile",
                    "com.capitalone.mobile",
                    "com.ally.MDM",
                    "com.td",
                    "com.bbva.bbvacontigo",
                    "com.hsbc.hsbcuk",
                    "com.barclays.android.barclaysmobilebanking",
                    "com.gr8rex.bankofscotland",
                    "com.starlingbank.android",
                    "com.revolut.revolut",
                    "com.monzo.android",
                    "com.n26.android")));

    /**
     * Package-name fragments that mark a protected app. Matched case-insensitively anywhere
     * in the package name, so "mybank" and "banking" are both caught. This over-blocks on
     * purpose: refusing a dictation costs one attempt, inserting into a banking field does
     * not.
     */
    private static final String[] PROTECTED_TOKENS = {
            "bank", "wallet", "pay", "password", "passwd", "vault", "authenticator",
            "creditcard"
    };

    private FieldGuard() {
    }

    /**
     * Classifies one field.
     *
     * @param editable    {@code AccessibilityNodeInfo.isEditable()}
     * @param password    {@code AccessibilityNodeInfo.isPassword()}
     * @param inputType   {@code AccessibilityNodeInfo.getInputType()}, or -1 when unknown
     * @param packageName the package that owns the field, or null when unknown
     */
    public static Verdict classify(boolean editable, boolean password, int inputType,
                                   String packageName) {
        if (isProtectedPackage(packageName)) return Verdict.PROTECTED_APP;
        // The platform's own password flag wins over anything the input type says.
        if (password) return Verdict.PASSWORD;
        if (inputType > 0) {
            int typeClass = inputType & MASK_CLASS;
            int variation = inputType & MASK_VARIATION;
            if (typeClass == CLASS_NUMBER) {
                return variation == NUMBER_VARIATION_PASSWORD
                        ? Verdict.PASSWORD : Verdict.NUMERIC;
            }
            if (typeClass == CLASS_PHONE) return Verdict.PHONE;
            if (typeClass == CLASS_TEXT && (variation == TEXT_VARIATION_PASSWORD
                    || variation == TEXT_VARIATION_VISIBLE_PASSWORD
                    || variation == TEXT_VARIATION_WEB_PASSWORD)) {
                return Verdict.PASSWORD;
            }
        }
        // An unknown input type on an editable, non-password node is allowed: insertion
        // through the input connection does not need to read the field.
        return editable ? Verdict.ELIGIBLE : Verdict.NOT_EDITABLE;
    }

    static Verdict classifyInput(int inputType, String packageName) {
        if (packageName == null || packageName.isEmpty()) return Verdict.NOT_EDITABLE;
        return classify((inputType & MASK_CLASS) == CLASS_TEXT, false, inputType, packageName);
    }

    static boolean isProtected(Verdict verdict) {
        return verdict != Verdict.ELIGIBLE && verdict != Verdict.NOT_EDITABLE;
    }

    /** True when the package is treated as banking, payment or a password manager. */
    public static boolean isProtectedPackage(String packageName) {
        if (packageName == null || packageName.isEmpty()) return false;
        if (PROTECTED_PACKAGES.contains(packageName)) return true;
        String lower = packageName.toLowerCase(Locale.ROOT);
        for (String token : PROTECTED_TOKENS) {
            if (lower.contains(token)) return true;
        }
        return false;
    }

    /** True when dictated text may be inserted. */
    public static boolean isEligible(boolean editable, boolean password, int inputType,
                                     String packageName) {
        return classify(editable, password, inputType, packageName) == Verdict.ELIGIBLE;
    }
}
