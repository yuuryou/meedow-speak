package app.meedow.stt.dictation;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * The protected-field rules the rebuild must not get wrong: dictated text never goes into a
 * password, PIN, numeric or phone field, and never into a banking or password-manager app.
 */
public class FieldGuardTest {

    // Values read from android.text.InputType in the platform android.jar.
    private static final int CLASS_TEXT = 0x00000001;
    private static final int CLASS_NUMBER = 0x00000002;
    private static final int CLASS_PHONE = 0x00000003;
    private static final int VARIATION_NORMAL = 0x00000000;
    private static final int VARIATION_URI = 0x00000010;
    private static final int VARIATION_PASSWORD = 0x00000080;
    private static final int VARIATION_VISIBLE_PASSWORD = 0x00000090;
    private static final int VARIATION_WEB_PASSWORD = 0x000000e0;
    private static final int NUMBER_VARIATION_NORMAL = 0x00000000;
    private static final int NUMBER_VARIATION_PASSWORD = 0x00000010;

    @Test
    public void ordinaryTextFieldIsEligible() {
        assertEquals(FieldGuard.Verdict.ELIGIBLE,
                FieldGuard.classify(true, false, CLASS_TEXT | VARIATION_NORMAL,
                        "com.whatsapp"));
    }

    @Test
    public void unknownInputTypeOnAnEditableFieldIsEligible() {
        // Insertion through the input connection does not need to read the field, so an
        // app that reports no input type is still usable.
        assertEquals(FieldGuard.Verdict.ELIGIBLE,
                FieldGuard.classify(true, false, -1, "com.slack"));
    }

    @Test
    public void nonEditableNodeIsRefused() {
        assertEquals(FieldGuard.Verdict.NOT_EDITABLE,
                FieldGuard.classify(false, false, CLASS_TEXT, "com.whatsapp"));
    }

    @Test
    public void platformPasswordFlagWins() {
        assertEquals(FieldGuard.Verdict.PASSWORD,
                FieldGuard.classify(true, true, CLASS_TEXT | VARIATION_NORMAL, "com.whatsapp"));
    }

    @Test
    public void everyPasswordVariationIsRefused() {
        assertEquals(FieldGuard.Verdict.PASSWORD,
                FieldGuard.classify(true, false, CLASS_TEXT | VARIATION_PASSWORD, "com.gmail"));
        assertEquals(FieldGuard.Verdict.PASSWORD,
                FieldGuard.classify(true, false, CLASS_TEXT | VARIATION_VISIBLE_PASSWORD,
                        "com.gmail"));
        assertEquals(FieldGuard.Verdict.PASSWORD,
                FieldGuard.classify(true, false, CLASS_TEXT | VARIATION_WEB_PASSWORD,
                        "com.android.chrome"));
    }

    @Test
    public void numericFieldsAreRefusedAndNumericPasswordIsAPassword() {
        assertEquals(FieldGuard.Verdict.NUMERIC,
                FieldGuard.classify(true, false, CLASS_NUMBER | NUMBER_VARIATION_NORMAL,
                        "com.whatsapp"));
        assertEquals(FieldGuard.Verdict.PASSWORD,
                FieldGuard.classify(true, false, CLASS_NUMBER | NUMBER_VARIATION_PASSWORD,
                        "com.whatsapp"));
    }

    @Test
    public void phoneFieldsAreRefused() {
        assertEquals(FieldGuard.Verdict.PHONE,
                FieldGuard.classify(true, false, CLASS_PHONE, "com.android.contacts"));
    }

    @Test
    public void urlFieldInAnOrdinaryAppIsStillEligible() {
        // A browser address bar is a normal text field; Flow shows the bubble there.
        assertEquals(FieldGuard.Verdict.ELIGIBLE,
                FieldGuard.classify(true, false, CLASS_TEXT | VARIATION_URI,
                        "com.android.chrome"));
    }

    @Test
    public void listedBankingAndVaultAppsAreRefused() {
        assertTrue(FieldGuard.isProtectedPackage("com.chase.sig.android"));
        assertTrue(FieldGuard.isProtectedPackage("com.paypal.android.p2pmobile"));
        assertTrue(FieldGuard.isProtectedPackage("com.bitwarden.android"));
        assertTrue(FieldGuard.isProtectedPackage("com.samsung.android.samsungpass"));
    }

    @Test
    public void unknownBankingPackagesAreCaughtByTheTokenMatch() {
        assertTrue(FieldGuard.isProtectedPackage("com.example.mybank.android"));
        assertTrue(FieldGuard.isProtectedPackage("tw.gov.banking.demo"));
        assertTrue(FieldGuard.isProtectedPackage("com.example.wallet"));
        assertTrue(FieldGuard.isProtectedPackage("com.example.payments"));
    }

    @Test
    public void ordinaryAppsAreNotProtected() {
        assertFalse(FieldGuard.isProtectedPackage("com.whatsapp"));
        assertFalse(FieldGuard.isProtectedPackage("com.google.android.gm"));
        assertFalse(FieldGuard.isProtectedPackage("com.openai.chatgpt"));
        assertFalse(FieldGuard.isProtectedPackage("com.slack"));
        assertFalse(FieldGuard.isProtectedPackage("com.android.chrome"));
        assertFalse(FieldGuard.isProtectedPackage(null));
        assertFalse(FieldGuard.isProtectedPackage(""));
    }

    @Test
    public void protectedAppOutranksAnOrdinaryField() {
        // A plain text field inside a banking app is still refused.
        assertEquals(FieldGuard.Verdict.PROTECTED_APP,
                FieldGuard.classify(true, false, CLASS_TEXT | VARIATION_NORMAL,
                        "com.chase.sig.android"));
    }

    @Test
    public void eligibilityHelperMatchesTheVerdict() {
        assertTrue(FieldGuard.isEligible(true, false, CLASS_TEXT | VARIATION_NORMAL,
                "com.whatsapp"));
        assertFalse(FieldGuard.isEligible(true, true, CLASS_TEXT | VARIATION_NORMAL,
                "com.whatsapp"));
    }

    @Test
    public void googleSearchCanUseAnActiveTextInputSession() {
        assertEquals(FieldGuard.Verdict.ELIGIBLE,
                FieldGuard.classifyInput(CLASS_TEXT | VARIATION_URI, "com.google.android.googlequicksearchbox"));
        assertEquals(FieldGuard.Verdict.NOT_EDITABLE,
                FieldGuard.classifyInput(0, "com.google.android.googlequicksearchbox"));
        assertEquals(FieldGuard.Verdict.PASSWORD, FieldGuard.classifyInput(
                CLASS_TEXT | VARIATION_PASSWORD, "com.google.android.googlequicksearchbox"));
        assertEquals(FieldGuard.Verdict.NOT_EDITABLE, FieldGuard.classifyInput(CLASS_TEXT, null));
    }
}
