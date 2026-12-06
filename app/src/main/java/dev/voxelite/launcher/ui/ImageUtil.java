package dev.voxelite.launcher.ui;

import java.io.ByteArrayInputStream;
import java.util.Base64;

import javafx.scene.image.Image;

/**
 * Imagen desde data URI (`data:image/png;base64,...`) de skin2D/mcstatus/mcsrvstat;
 * los data URI no funcionan como `-fx-background-image` en JavaFX → se cargan
 * vía `Image(ByteArrayInputStream)`.
 */
public final class ImageUtil {

    private ImageUtil() {
    }

    public static Image fromDataUri(String uri) {
        int comma = uri.indexOf(',');
        if (uri == null || comma < 0) {
            return defaultHead();
        }
        byte[] bytes = Base64.getDecoder().decode(uri.substring(comma + 1));
        return new Image(new ByteArrayInputStream(bytes), 40, 40, true, true);
    }

    public static Image resource(String path) {
        return new Image(ImageUtil.class.getResource(path).toExternalForm());
    }

    public static Image defaultHead() {
        return resource("/images/default/steve.png");
    }

    public static Image defaultIcon() {
        return resource("/images/icon.png");
    }
}
