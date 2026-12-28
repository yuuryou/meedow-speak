package app.meedow.stt.engine;

import java.util.Arrays;
import org.junit.Test;
import static org.junit.Assert.assertEquals;

public class TranscriptPolisherTest {
    @Test public void mandarinFillersAndExplicitRepairs() {
        TranscriptPolisher clean = new TranscriptPolisher(SpeechEngine.Language.AUTO,false,Arrays.asList(),true);
        assertEquals("我明天要去臺北。",clean.polish("嗯，那個，我我明天要去臺北。"));
        assertEquals("請改到下午三點。",clean.polish("請改到上午十點，說錯了，是下午三點。"));
        assertEquals("我明天要去台中。",clean.polish("嗯，那個，我我明天要去台北，呃，不對，是台中。"));
        assertEquals("那個人想想還是不要去。",clean.polish("那個人想想還是不要去。"));
        assertEquals("我明天去。",clean.polish("我今天，\n不對，是明天去。"));
    }

    @Test public void rejectRiskyProofreading() {
        org.junit.Assert.assertTrue(LocalCleanup.safe("到家了。\n\n今天有會意。","到家了。\n\n今天有會議。"));
        org.junit.Assert.assertFalse(LocalCleanup.safe("到家了。\n\n今天有會意。","到家了。今天有會議。"));
        org.junit.Assert.assertTrue(LocalCleanup.safe("今天的會意改到下午三點。","今天的會議改到下午三點。"));
        org.junit.Assert.assertFalse(LocalCleanup.safe("明天不要取消會議。","明天要取消會議。"));
        org.junit.Assert.assertFalse(LocalCleanup.safe("見面時間是 3:45","見面時間是 3:46"));
        org.junit.Assert.assertFalse(LocalCleanup.safe("你好嗎？","我很好，謝謝你的關心。"));
    }

    @Test public void preserveMeaningfulRepetitionAndOrdinals() {
        TranscriptPolisher polish = new TranscriptPolisher(SpeechEngine.Language.EN,
                false, Arrays.asList());
        assertEquals("She had had a very very long day.", polish.polish("she had had a very very long day"));
        assertEquals("I know that that works.", polish.polish("i know that that works"));
        assertEquals("My first job and second job.", polish.polish("my first job and second job"));
        assertEquals("1. Call.\n2. Write.", polish.polish("first call second write"));
        assertEquals("Please call.", polish.polish("please please call"));
    }

    @Test public void namesUseSavedCasingAndMatchWholeWords() {
        TranscriptPolisher polish = new TranscriptPolisher(SpeechEngine.Language.AUTO,
                false, Arrays.asList("AI", "Meedow", "Meedow STT"));
        assertEquals("I paid for Meedow STT and AI.", polish.polish("i paid for meedow stt and ai"));
    }

    @Test public void traditionalLexiconSurvivesSimplifiedInput() {
        TranscriptPolisher polish = new TranscriptPolisher(SpeechEngine.Language.AUTO,
                false, Arrays.asList("一隻小貓"));
        assertEquals("這是一隻小貓。", polish.polish("这是一只小猫"));
    }

    @Test public void keepShortRepliesAfterSpeechDetection() {
        for (String reply : Arrays.asList("Thank you!", "Bye.", "You")) {
            assertEquals(reply, RecognitionPolicy.sanitizeDecodedSegment(
                    reply, "en", SpeechEngine.Language.AUTO));
        }
    }
    @Test public void directModeNeverConvertsScript() {
        TranscriptPolisher polish = new TranscriptPolisher(SpeechEngine.Language.AUTO,
                false, Arrays.asList("軟體"), true);
        assertEquals("臺灣軟體。", polish.polish("臺灣軟體"));
        assertEquals("台湾软件。", polish.polish("台湾软件"));
        assertEquals("软件和软体。", polish.polish("软件和软体"));
    }

    @Test public void riskCandidatesCanOnlyBeReviewed() {
        for (String phrase : Arrays.asList("Subscribe","Thank you for watching.","字幕提供","謝謝觀看")) {
            assertEquals("", RecognitionPolicy.sanitizeDecodedSegment(phrase,"zh",SpeechEngine.Language.AUTO));
            assertEquals(phrase,RecognitionPolicy.reviewCandidate(phrase,"zh",SpeechEngine.Language.AUTO));
        }
        assertEquals("",RecognitionPolicy.reviewCandidate("字幕提供","zh",SpeechEngine.Language.EN));
    }

    @Test public void snippetsAreWholeWordNonRecursiveAndLiteral() {
        DictationRules rules = new DictationRules("meadow speak => Meedow Speak\nAI => $1\\n人工智慧\n人工智慧 => AI");
        assertEquals("Meedow Speak paid $1\n人工智慧.",rules.apply("Meadow speak paid AI.",false));
        assertEquals("a@b.com 20 kg",rules.apply("a at b dot com 20 kilograms",true));
        assertEquals("Call",DictationRules.agreement("Call mom","Call Mike"));
    }

    @Test public void englishBacktrackSelfCorrections() {
        TranscriptPolisher polish = new TranscriptPolisher(SpeechEngine.Language.EN,
                false, Arrays.asList());
        assertEquals("Let's meet on Tuesday.", polish.polish("let's meet on Monday, actually Tuesday"));
        assertEquals("Call me at 3 pm.", polish.polish("call me at 2 pm wait no 3 pm"));
        assertEquals("Book the flight for Friday.", polish.polish("book the flight for Thursday, sorry no Friday"));
        assertEquals("Bring water.", polish.polish("bring coffee scratch that water"));
        assertEquals("Meet downtown.", polish.polish("meet uptown, never mind downtown"));
        assertEquals("Use green.", polish.polish("use blue wait no green"));
        assertEquals("Please send the report to Rob.", polish.polish("please send the report to Bob, wait, no, Rob"));
        assertEquals("I never mind helping.", polish.polish("I never mind helping"));
        assertEquals("Never mind, I will call later.", polish.polish("never mind, I will call later"));
    }

    @Test public void expandedSmartRulesAndCountValidation() {
        DictationRules rules = new DictationRules("foo => bar\nhello => world");
        assertEquals(2, rules.count());
        assertEquals(2, DictationRules.countValid("foo => bar\n\nhello => world"));
        assertEquals(0, DictationRules.countValid(""));
        assertEquals(0, DictationRules.countValid(null));
        assertEquals(-1, DictationRules.countValid("missing arrow"));
        assertEquals(-1, DictationRules.countValid("dup => one\ndup => two"));

        assertEquals("Line one\nLine two", rules.apply("Line one new line Line two", true));
        assertEquals("甲\n乙", rules.apply("甲換行乙", true));
        assertEquals("甲\n乙", rules.apply("甲换行乙", true));
        assertEquals("Items\n• milk", rules.apply("Items bullet point milk", true));
        assertEquals("清單\n• 牛奶", rules.apply("清單項目符號：牛奶", true));
        assertEquals("5 km 12 cm 3 m 22° 15 min 2 hr",
                rules.apply("5 kilometers 12 centimeters 3 meters 22 degrees 15 minutes 2 hours", true));
        assertEquals("hi@meedow.io dev@meedow.ai",
                rules.apply("hi at meedow dot io dev at meedow dot ai", true));
    }

    @Test public void localCleanupStylesTransformsAndGuards() {
        String en = "Please send the 3 reports tomorrow, do not delay.";
        for (LocalCleanup.Style style : LocalCleanup.Style.values()) {
            String p = LocalCleanup.prompt(en, false, style);
            org.junit.Assert.assertTrue(p.contains("<|im_start|>system\n"));
            org.junit.Assert.assertTrue(p.contains(en));
        }
        String zh = "請明天寄出這 3 份報告，不要延遲。";
        org.junit.Assert.assertTrue(LocalCleanup.prompt(zh, false, LocalCleanup.Style.PROFESSIONAL).contains("台灣繁體中文"));
        org.junit.Assert.assertTrue(LocalCleanup.prompt(zh, true, LocalCleanup.Style.BULLETS).contains("简体中文"));
        org.junit.Assert.assertEquals(LocalCleanup.prompt(en, false), LocalCleanup.prompt(en, false, LocalCleanup.Style.NATURAL));

        // safeStyle allows concise/professional/bullets while enforcing safety guards
        org.junit.Assert.assertTrue(LocalCleanup.safeStyle(
                "Please uh send the 3 reports tomorrow, do not delay.",
                "Send 3 reports tomorrow; do not delay.",
                LocalCleanup.Style.CONCISE));
        org.junit.Assert.assertTrue(LocalCleanup.safeStyle(
                "Need 2 tickets for Friday and do not forget passes.",
                "Could you please arrange 2 tickets for Friday? Please do not forget the passes.",
                LocalCleanup.Style.PROFESSIONAL));
        org.junit.Assert.assertTrue(LocalCleanup.safeStyle(
                "Buy 2 apples and do not buy soda.",
                "- Buy 2 apples\n- Do not buy soda",
                LocalCleanup.Style.BULLETS));
        // Reject altered numbers, flipped negations, special tokens, replacement char, chatter prefixes
        org.junit.Assert.assertFalse(LocalCleanup.safeStyle(en, "Send 4 reports tomorrow, do not delay.", LocalCleanup.Style.CONCISE));
        org.junit.Assert.assertFalse(LocalCleanup.safeStyle(en, "Send 3 reports tomorrow.", LocalCleanup.Style.CONCISE));
        org.junit.Assert.assertFalse(LocalCleanup.safeStyle(en, "Send 3 reports <|im_end|> do not delay.", LocalCleanup.Style.PROFESSIONAL));
        org.junit.Assert.assertFalse(LocalCleanup.safeStyle(en, "Send 3 reports \uFFFD do not delay.", LocalCleanup.Style.CASUAL));
        org.junit.Assert.assertFalse(LocalCleanup.safeStyle(en, "Sure, here is the rewrite: send 3 reports, do not delay.", LocalCleanup.Style.PROFESSIONAL));
        org.junit.Assert.assertFalse(LocalCleanup.safeStyle(zh, "好的：請明天寄出這 3 份報告，不要延遲。", LocalCleanup.Style.CONCISE));
        org.junit.Assert.assertFalse(LocalCleanup.safeStyle(zh, "以下是清單：\n- 3 份報告，不要延遲", LocalCleanup.Style.BULLETS));

        for (LocalCleanup.Transform action : LocalCleanup.Transform.values()) {
            String tp = LocalCleanup.transformPrompt(en, false, action);
            org.junit.Assert.assertTrue(tp.contains("<|im_start|>assistant\n"));
            org.junit.Assert.assertTrue(tp.contains(en));
        }
        org.junit.Assert.assertTrue(LocalCleanup.transformPrompt(zh, false, LocalCleanup.Transform.TRANSLATE).contains("English"));
        org.junit.Assert.assertTrue(LocalCleanup.transformPrompt(en, false, LocalCleanup.Transform.TRANSLATE).contains("Taiwan Traditional Chinese"));
        org.junit.Assert.assertTrue(LocalCleanup.transformPrompt(en, true, LocalCleanup.Transform.TRANSLATE).contains("Simplified Chinese"));
        org.junit.Assert.assertTrue(LocalCleanup.transformPrompt(zh, false, LocalCleanup.Transform.ACTION_ITEMS).contains("待辦事項"));
        org.junit.Assert.assertTrue(LocalCleanup.transformPrompt(en, false, LocalCleanup.Transform.ACTION_ITEMS).contains("action items"));
    }

    @Test public void localAgreementAndHintPrefixInvariance() {
        // Case and trailing punctuation tolerant LocalAgreement-2
        assertEquals("call Mom", DictationRules.agreement("Call mom,", "call Mom tomorrow"));
        assertEquals("今天天氣", DictationRules.agreement("今天天氣，", "今天天氣不錯"));

        // Hints sit inside the user suffix so the system + user header stays byte-identical for KV reuse.
        String base = LocalCleanup.prompt("Deploy kubernetis", false, LocalCleanup.Style.NATURAL, null);
        String hinted = LocalCleanup.prompt("Deploy kubernetis", false, LocalCleanup.Style.NATURAL,
                Arrays.asList("Kubernetes", "Meedow Speak"));
        String marker = "<|im_start|>user\n";
        int bIdx = base.indexOf(marker) + marker.length();
        int hIdx = hinted.indexOf(marker) + marker.length();
        assertEquals(base.substring(0, bIdx), hinted.substring(0, hIdx));
        org.junit.Assert.assertTrue(hinted.substring(hIdx).startsWith("[Terms: Kubernetes, Meedow Speak]\n"));

        // Reject [Terms: leak in safeStyle
        org.junit.Assert.assertFalse(LocalCleanup.safeStyle(
                "Deploy kubernetis",
                "[Terms: Kubernetes] Deploy Kubernetes",
                LocalCleanup.Style.NATURAL));
    }
}
