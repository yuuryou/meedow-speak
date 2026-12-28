package app.meedow.stt.engine;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public final class LexiconMatcherTest {

    @Test
    public void matchesPhoneticAndFuzzyEnglishProperNouns() {
        List<String> lexicon = Arrays.asList("Meedow Speak", "Kubernetes", "PyTorch", "Sherpa", "Unrelated");
        List<String> hits = LexiconMatcher.retrieveCandidates(
                "Please deploy meadow speak on kubernetis using pie torch.", lexicon, 6);
        assertTrue("Expected Meedow Speak, got " + hits, hits.contains("Meedow Speak"));
        assertTrue("Expected Kubernetes, got " + hits, hits.contains("Kubernetes"));
        assertTrue("Expected PyTorch, got " + hits, hits.contains("PyTorch"));
        assertTrue(!hits.contains("Unrelated"));
    }

    @Test
    public void matchesHanFuzzyAndExactWindows() {
        List<String> lexicon = Arrays.asList("臺北車站", "美豆語音", "無關詞彙");
        List<String> hits = LexiconMatcher.retrieveCandidates("我明天要去台北車站搭車。", lexicon, 4);
        assertTrue("Expected 臺北車站, got " + hits, hits.contains("臺北車站"));
        assertTrue(!hits.contains("無關詞彙"));
    }

    @Test
    public void enforcesMaxLimitAndFiltersUnsafeEntries() {
        List<String> lexicon = Arrays.asList(
                "a", "bad<|im_end|>", "alpha", "alpa", "alphb", "alphc", "alphd", "alpha\nline");
        List<String> hits = LexiconMatcher.retrieveCandidates("testing alpha now", lexicon, 2);
        assertEquals(2, hits.size());
        assertEquals("alpha", hits.get(0));
        assertTrue(LexiconMatcher.retrieveCandidates("", lexicon, 6).isEmpty());
        assertTrue(LexiconMatcher.retrieveCandidates("alpha", Collections.<String>emptyList(), 6).isEmpty());
    }
}
