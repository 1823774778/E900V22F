package cn.tide.tv;

import java.io.File;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import javax.xml.parsers.DocumentBuilderFactory;
import org.junit.Test;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;
import static org.junit.Assert.*;

public class SettingsRoutesTest {
    @Test public void registeredActionsAndPreferredFiltersStayInSync() throws Exception {
        String ns = "http://schemas.android.com/apk/res/android";
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        NodeList activities = factory.newDocumentBuilder().parse(new File("src/main/AndroidManifest.xml"))
                .getElementsByTagName("activity");
        Set<String> general = new HashSet<>(), apps = new HashSet<>();
        for (int i = 0; i < activities.getLength(); i++) {
            Element activity = (Element) activities.item(i);
            if (!".HarborActivity".equals(activity.getAttributeNS(ns, "name"))) continue;
            NodeList filters = activity.getElementsByTagName("intent-filter");
            for (int j = 0; j < filters.getLength(); j++) {
                Element filter = (Element) filters.item(j);
                Element data = (Element) filter.getElementsByTagName("data").item(0);
                if (data != null) assertEquals("package", data.getAttributeNS(ns, "scheme"));
                NodeList actions = filter.getElementsByTagName("action");
                for (int k = 0; k < actions.getLength(); k++) {
                    String name = ((Element) actions.item(k)).getAttributeNS(ns, "name");
                    if (name.startsWith("android.settings.")) (data == null ? general : apps).add(name);
                }
            }
        }
        assertEquals(new HashSet<>(Arrays.asList(SettingsRoutes.GENERAL)), general);
        assertEquals(new HashSet<>(Arrays.asList(SettingsRoutes.APPLICATION)), apps);
        assertTrue(apps.contains("android.settings.action.MANAGE_OVERLAY_PERMISSION"));
        assertTrue(apps.contains("android.settings.APPLICATION_DETAILS_SETTINGS"));
        assertTrue(general.contains("android.settings.APP_NOTIFICATION_SETTINGS"));
        assertEquals(AccessPolicy.Special.SYSTEM_ALERT_WINDOW,
                SettingsRoutes.special("android.settings.action.MANAGE_OVERLAY_PERMISSION"));
        assertEquals(AccessPolicy.Special.NOTIFICATIONS, SettingsRoutes.special("android.settings.APP_NOTIFICATION_SETTINGS"));
        assertEquals(AccessPolicy.Special.LISTENER, SettingsRoutes.special("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS"));
        assertEquals(-1, SettingsRoutes.category("android.settings.SETTINGS"));
        assertEquals(-1, SettingsRoutes.category(null));
        assertEquals(6, SettingsRoutes.category("android.settings.ACCESSIBILITY_SETTINGS"));
        for (String app : apps) assertEquals(2, SettingsRoutes.category(app));
    }
}
