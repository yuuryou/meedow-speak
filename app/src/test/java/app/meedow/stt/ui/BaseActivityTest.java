package app.meedow.stt.ui;

import android.view.View;
import android.view.WindowInsetsController;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class BaseActivityTest {

    @Test
    public void systemBarsAppearanceMatchesDarkAndLightHeaderStates() {
        assertEquals(
                WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS,
                BaseActivity.systemBarsAppearanceFlags(false, false));
        assertEquals(
                WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                        | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS,
                BaseActivity.systemBarsAppearanceFlags(false, true));
        assertEquals(0, BaseActivity.systemBarsAppearanceFlags(true, false));
        assertEquals(0, BaseActivity.systemBarsAppearanceFlags(true, true));
    }

    @SuppressWarnings("deprecation")
    @Test
    public void legacySystemUiFlagsPreserveUnrelatedBits() {
        int unrelated = View.SYSTEM_UI_FLAG_LAYOUT_STABLE;
        int lightDarkHeader = BaseActivity.legacySystemUiFlags(unrelated, false, false);
        assertEquals(unrelated | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR, lightDarkHeader);

        int lightLightHeader = BaseActivity.legacySystemUiFlags(unrelated, false, true);
        assertEquals(
                unrelated
                        | View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
                        | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR,
                lightLightHeader);

        int darkMode = BaseActivity.legacySystemUiFlags(lightLightHeader, true, true);
        assertEquals(unrelated, darkMode);
    }

    @Test
    public void onCreateDoesNotQueryInsetsControllerBeforeDecorViewIsInitialized() throws Exception {
        File sourceFile = resolveAppFile("src/main/java/app/meedow/stt/ui/BaseActivity.java");
        String src = new String(Files.readAllBytes(sourceFile.toPath()), StandardCharsets.UTF_8);

        int onCreateIdx = src.indexOf("protected void onCreate(");
        int onContentIdx = src.indexOf("public void onContentChanged(");
        assertTrue("onCreate not found", onCreateIdx >= 0);
        assertTrue("onContentChanged not found", onContentIdx > onCreateIdx);

        String onCreateBody = src.substring(onCreateIdx, onContentIdx);
        assertFalse(
                "BaseActivity.onCreate() must not call applySystemBarAppearance() before setContentView()",
                onCreateBody.contains("applySystemBarAppearance"));
        assertFalse(
                "BaseActivity.onCreate() must not call getInsetsController() before DecorView exists",
                onCreateBody.contains("getInsetsController"));

        int applyIdx = src.indexOf("private void applySystemBarAppearance(");
        assertTrue("applySystemBarAppearance not found", applyIdx >= 0);
        String applyBody = src.substring(applyIdx).replaceAll("//[^\\n]*", "");
        int decorIdx = applyBody.indexOf("getDecorView()");
        int controllerIdx = applyBody.indexOf("getInsetsController()");
        assertTrue("applySystemBarAppearance must initialize decor view first", decorIdx >= 0);
        assertTrue("applySystemBarAppearance must query insets controller after decor view",
                controllerIdx > decorIdx);
    }

    @Test
    public void everyManifestActivityClassAndReferencedLayoutExists() throws Exception {
        File manifestFile = resolveAppFile("src/main/AndroidManifest.xml");
        String manifest = new String(Files.readAllBytes(manifestFile.toPath()), StandardCharsets.UTF_8);

        Matcher m = Pattern.compile("<activity[^>]*android:name=\"([^\"]+)\"").matcher(manifest);
        int count = 0;
        while (m.find()) {
            count++;
            String name = m.group(1);
            String fqcn = name.startsWith(".") ? "app.meedow.stt" + name : name;
            File javaFile = resolveAppFile("src/main/java/" + fqcn.replace('.', '/') + ".java");
            assertTrue("Missing Activity source for " + fqcn, javaFile.isFile());

            String src = new String(Files.readAllBytes(javaFile.toPath()), StandardCharsets.UTF_8);
            Matcher layoutMatcher = Pattern.compile("setContentView\\(R\\.layout\\.([a-z0-9_]+)\\)").matcher(src);
            while (layoutMatcher.find()) {
                String layout = layoutMatcher.group(1);
                File layoutFile = resolveAppFile("src/main/res/layout/" + layout + ".xml");
                assertTrue("Missing layout XML " + layout + " referenced by " + fqcn, layoutFile.isFile());
            }
        }
        assertTrue("Expected at least 10 declared activities", count >= 10);
    }

    private static File resolveAppFile(String relative) {
        File direct = new File(relative);
        if (direct.exists()) return direct;
        return new File("app/" + relative);
    }
}
