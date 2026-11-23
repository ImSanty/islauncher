package dev.voxelite.launcher.core.news;

import com.google.gson.annotations.SerializedName;

/**
 * Item de news (T1.5): esquema del news.json del servidor y del parser RSS
 * (title, content:encoded, dc:creator, pubDate).
 */
public record NewsItem(
    String title,
    String content,
    String author,
    @SerializedName("publish_date") String publishDate) {

    static NewsItem fromXml(String title, String content, String author, String pubDate) {
        return new NewsItem(title, content, author, pubDate);
    }
}
