package com.termux.app;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.w3c.dom.Attr;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NamedNodeMap;
import org.w3c.dom.NodeList;

import java.io.File;

import javax.xml.parsers.DocumentBuilderFactory;

/**
 * Kilux 只提供矩形桌面图标：清单里不声明 android:roundIcon，也不再有 round 资源。
 * 手机桌面“有圆用圆、没圆用方”的设置这时会落到方形（矩形）形状。
 *
 * <p>SDK 的 android.jar 没有公开 {@code roundIcon} 字段可断言，所以直接读源清单。</p>
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class KiluxLauncherIconTest {

    private static final String ANDROID_NS = "http://schemas.android.com/apk/res/android";

    private static Document readManifest() throws Exception {
        File manifest = findManifest();
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        return factory.newDocumentBuilder().parse(manifest);
    }

    private static File findManifest() {
        File dir = new File(System.getProperty("user.dir", ".")).getAbsoluteFile();
        for (int i = 0; i < 4 && dir != null; i++) {
            File candidate = new File(dir, "src/main/AndroidManifest.xml");
            if (candidate.isFile()) {
                return candidate;
            }
            dir = dir.getParentFile();
        }
        fail("找不到 src/main/AndroidManifest.xml（user.dir=" + System.getProperty("user.dir") + "）");
        return null;
    }

    private static boolean hasRoundIcon(Element element) {
        NamedNodeMap attributes = element.getAttributes();
        for (int i = 0; i < attributes.getLength(); i++) {
            Attr attr = (Attr) attributes.item(i);
            if ("roundIcon".equals(attr.getLocalName())
                && ANDROID_NS.equals(attr.getNamespaceURI())) {
                return true;
            }
        }
        return false;
    }

    @Test
    public void manifestHasNoRoundIcon() throws Exception {
        Document document = readManifest();

        Element application = (Element) document.getElementsByTagName("application").item(0);
        assertNotNull(application);
        assertFalse("<application> 不应声明 android:roundIcon", hasRoundIcon(application));

        NodeList aliases = document.getElementsByTagName("activity-alias");
        int iconAliases = 0;
        for (int i = 0; i < aliases.getLength(); i++) {
            Element alias = (Element) aliases.item(i);
            String name = alias.getAttributeNS(ANDROID_NS, "name");
            if (name == null || !name.startsWith(".app.launcher.Icon")) {
                assertFalse(name + " 不应声明 android:roundIcon", hasRoundIcon(alias));
                continue;
            }
            iconAliases++;
            assertFalse(name + " 不应声明 android:roundIcon", hasRoundIcon(alias));
            assertTrue(name + " 需要方形图标", alias.hasAttributeNS(ANDROID_NS, "icon"));
        }
        assertEqualsInt("应有 20 个图标轮换 alias", 20, iconAliases);
    }

    private static void assertEqualsInt(String message, int expected, int actual) {
        if (expected != actual) {
            org.junit.Assert.fail(message + "：expected " + expected + " but was " + actual);
        }
    }
}
