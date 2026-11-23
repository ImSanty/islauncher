package dev.voxelite.launcher.core;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;

import org.junit.jupiter.api.Test;

import dev.voxelite.launcher.core.news.NewsItem;
import dev.voxelite.launcher.core.news.RssParser;

class RssParserTest {

    private static final String RSS = """
        <?xml version="1.0" encoding="UTF-8"?>
        <rss version="2.0" xmlns:dc="http://purl.org/dc/elements/1.1/" xmlns:content="http://purl.org/rss/1.0/modules/content/">
          <channel>
            <title>Feed</title>
            <item>
              <title>Item uno</title>
              <content:encoded><![CDATA[<p>Hola 1</p>]]></content:encoded>
              <dc:creator>SantiAgüero</dc:creator>
              <pubDate>2025-12-30 15:51:00</pubDate>
            </item>
            <item>
              <title>Item dos</title>
              <content:encoded><![CDATA[<p>Hola 2</p>]]></content:encoded>
              <dc:creator>Autor2</dc:creator>
              <pubDate>2026-01-02 10:00:00</pubDate>
            </item>
          </channel>
        </rss>""";

    private static final String SINGLE = """
        <?xml version="1.0" encoding="UTF-8"?>
        <rss xmlns:dc="http://purl.org/dc/elements/1.1/" xmlns:content="http://purl.org/rss/1.0/modules/content/">
          <channel>
            <item>
              <title>Item único</title>
              <content:encoded><![CDATA[<p>Solo uno</p>]]></content:encoded>
              <dc:creator>Uno</dc:creator>
              <pubDate>2026-01-01 00:00:00</pubDate>
            </item>
          </channel>
        </rss>""";

    @Test
    void parseaItemsConCamposOriginales() {
        List<NewsItem> items = RssParser.parse(RSS);
        assertEquals(2, items.size());
        assertEquals("Item uno", items.get(0).title());
        assertEquals("<p>Hola 1</p>", items.get(0).content());
        assertEquals("SantiAgüero", items.get(0).author());
        assertEquals("2025-12-30 15:51:00", items.get(0).publishDate());
        assertEquals("Item dos", items.get(1).title());
    }

    @Test
    void unSoloItemFunciona() {
        List<NewsItem> items = RssParser.parse(SINGLE);
        assertEquals(1, items.size());
        assertEquals("Item único", items.get(0).title());
    }
}
