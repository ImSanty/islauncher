package dev.voxelite.launcher.core;

import static org.junit.jupiter.api.Assertions.*;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.util.Base64;

import javax.imageio.ImageIO;

import org.junit.jupiter.api.Test;

import dev.voxelite.launcher.core.skin.SkinHead;

class SkinHeadTest {

    private byte[] fixturePng() throws Exception {
        try (InputStream in = SkinHeadTest.class.getResourceAsStream("/fixtures/steve.png")) {
            assertNotNull(in, "fixture steve.png ausente");
            return in.readAllBytes();
        }
    }

    @Test
    void headEs8x8YDataUri() throws Exception {
        String head = SkinHead.createHeadTexture(Base64.getEncoder().encodeToString(fixturePng()));
        assertTrue(head.startsWith("data:image/png;base64,"), "canvas.toDataURL del original es data URI");
        BufferedImage img = ImageIO.read(new ByteArrayInputStream(
            Base64.getDecoder().decode(head.substring(head.indexOf(',') + 1))));
        assertEquals(8, img.getWidth());
        assertEquals(8, img.getHeight());
        // el head crop de Steve no es transparente
        assertTrue((img.getRGB(0, 0) >>> 24) > 0, "pixel (0,0) del head debe tener color");
    }

    @Test
    void aceptaDataUri() throws Exception {
        String dataUri = "data:image/png;base64," + Base64.getEncoder().encodeToString(fixturePng());
        String head = SkinHead.createHeadTexture(dataUri);
        assertTrue(head.startsWith("data:image/png;base64,"));
    }

    @Test
    void srcOverComponeAlpha() {
        // overlay opaco reemplaza el destino
        int opaco = 0xFF102030;
        assertEquals(opaco, SkinHead.srcOver(opaco, 0x80405060));
        // src transparente deja el destino
        assertEquals(0x80405060, SkinHead.srcOver(0x00102030, 0x80405060));
    }
}
