package app.meedow.stt;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import org.junit.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class StringParityTest {

    private static final Pattern FORMAT_SPEC = Pattern.compile("%(?:(\\d+)\\$)?[-#+ 0,(]*(?:\\d+)?(?:\\.\\d+)?[a-zA-Z]");

    @Test
    public void zhAndZhTwMatchAllTranslatableKeysAndFormatSpecifiers() throws Exception {
        Map<String, String> en = loadStrings("values/strings.xml", true);
        Map<String, String> zh = loadStrings("values-zh/strings.xml", false);
        Map<String, String> zhTw = loadStrings("values-zh-rTW/strings.xml", false);

        assertTrue("Expected non-empty default strings.xml", en.size() > 200);

        Set<String> enKeys = new TreeSet<String>(en.keySet());
        Set<String> zhKeys = new TreeSet<String>(zh.keySet());
        Set<String> zhTwKeys = new TreeSet<String>(zhTw.keySet());

        assertEquals("values-zh key mismatch vs values", enKeys, zhKeys);
        assertEquals("values-zh-rTW key mismatch vs values", enKeys, zhTwKeys);

        for (String key : enKeys) {
            List<String> expected = extractFormatSpecs(en.get(key));
            assertEquals("Format specifier mismatch in values-zh for " + key,
                    expected, extractFormatSpecs(zh.get(key)));
            assertEquals("Format specifier mismatch in values-zh-rTW for " + key,
                    expected, extractFormatSpecs(zhTw.get(key)));
        }
    }

    private static Map<String, String> loadStrings(String relativePath, boolean skipNonTranslatable) throws Exception {
        File file = new File("src/main/res/" + relativePath);
        if (!file.exists()) {
            file = new File("app/src/main/res/" + relativePath);
        }
        assertTrue("Missing strings resource: " + file.getPath(), file.exists());

        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        DocumentBuilder builder = factory.newDocumentBuilder();
        Document doc = builder.parse(file);
        NodeList nodes = doc.getElementsByTagName("string");
        Map<String, String> out = new LinkedHashMap<String, String>();
        for (int i = 0; i < nodes.getLength(); i++) {
            Node node = nodes.item(i);
            if (!(node instanceof Element)) continue;
            Element el = (Element) node;
            if (skipNonTranslatable && "false".equals(el.getAttribute("translatable"))) {
                continue;
            }
            out.put(el.getAttribute("name"), el.getTextContent());
        }
        return out;
    }

    private static List<String> extractFormatSpecs(String value) {
        List<String> specs = new ArrayList<String>();
        if (value == null) return specs;
        String cleaned = value.replace("%%", "");
        Matcher matcher = FORMAT_SPEC.matcher(cleaned);
        while (matcher.find()) {
            specs.add(matcher.group());
        }
        Collections.sort(specs);
        return specs;
    }
}
