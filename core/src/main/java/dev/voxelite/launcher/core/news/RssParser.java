package dev.voxelite.launcher.core.news;

import java.io.StringReader;
import java.util.ArrayList;
import java.util.List;

import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamReader;

/**
 * Parser RSS (T1.5) — equivalente al xml-js compact del original:
 * lee `rss/channel/item[]` y mapea title, content:encoded, dc:creator, pubDate.
 * Un solo item (no-array en el original) se trata igual: la iteración
 * StAX captura todos los items.
 */
public final class RssParser {

    private RssParser() {
    }

    /** Nombre con prefijo (content:encoded, dc:creator), como las keys de xml-js. */
    private static String prefixedName(XMLStreamReader r) {
        String prefix = r.getPrefix();
        return prefix == null || prefix.isEmpty() ? r.getLocalName() : prefix + ":" + r.getLocalName();
    }

    public static List<NewsItem> parse(String xml) {
        List<NewsItem> items = new ArrayList<>();
        try {
            XMLInputFactory factory = XMLInputFactory.newInstance();
            // XMLInputFactory no tiene setFeature en JDK 21: se usan las properties estándar
            factory.setProperty(XMLInputFactory.SUPPORT_DTD, false);
            factory.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false);
            XMLStreamReader r = factory.createXMLStreamReader(new StringReader(xml));

            boolean inItem = false;
            String field = null;
            StringBuilder value = new StringBuilder();
            String title = null;
            String content = null;
            String author = null;
            String pubDate = null;

            while (r.hasNext()) {
                int event = r.next();
                if (event == XMLStreamConstants.START_ELEMENT) {
                    String name = prefixedName(r); // "content:encoded"/"dc:creator" con prefijo, como xml-js
                    if (name.equals("item")) {
                        inItem = true;
                        title = content = author = pubDate = null;
                    } else if (inItem) {
                        field = name;
                        value.setLength(0);
                    }
                } else if (event == XMLStreamConstants.CHARACTERS && inItem && field != null) {
                    value.append(r.getText());
                } else if (event == XMLStreamConstants.END_ELEMENT && inItem) {
                    String name = prefixedName(r);
                    if (name.equals("item")) {
                        items.add(NewsItem.fromXml(title, content, author, pubDate));
                        inItem = false;
                        field = null;
                    } else if (name.equals(field)) {
                        String text = value.toString().trim();
                        switch (name) {
                            case "title" -> title = text;
                            case "content:encoded" -> content = text;
                            case "dc:creator" -> author = text;
                            case "pubDate" -> pubDate = text;
                        }
                        field = null;
                    }
                }
            }
        } catch (Exception e) {
            throw new RuntimeException("RSS parse failed", e);
        }
        return items;
    }
}
