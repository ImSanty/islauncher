package dev.voxelite.launcher.core.skin;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Base64;

import javax.imageio.ImageIO;

import dev.voxelite.launcher.core.net.Http;

/**
 * Skin head renderer (T1.8): crop (8,8,8,8) + overlay (40,8,8,8) sobre canvas
 * 8x8, composited alpha src-over (equivalente a canvas.drawImage del original),
 * → data URI PNG. Sin JavaFX (BufferedImage).
 */
public final class SkinHead {

    private SkinHead() {
    }

    /** Acepta base64 raw, data URI, o URL http(s) de la skin. */
    public static String createHeadTexture(String skin) throws IOException {
        byte[] png;
        String data = skin;
        if (data.startsWith("http")) {
            data = Base64.getEncoder().encodeToString(Http.getBytes(data));
        }
        if (data.startsWith("data:image")) {
            data = data.substring(data.indexOf(',') + 1);
        }
        try {
            png = Base64.getDecoder().decode(data);
        } catch (IllegalArgumentException e) {
            // X6: un base64 inválido lanzaba IllegalArgumentException
            // (unchecked) que escapaba del contrato `throws IOException`.
            throw new IOException("base64 de skin inválido", e);
        }

        BufferedImage src = ImageIO.read(new ByteArrayInputStream(png));
        if (src == null) {
            // X6: ImageIO.read devuelve null (no lanza) con bytes corruptos o
            // no-imagen → el crop tiraba NPE en src.getWidth().
            throw new IOException("bytes de skin no reconocidos como imagen");
        }
        BufferedImage head = new BufferedImage(8, 8, BufferedImage.TYPE_INT_ARGB);
        int[][] regions = { { 8, 8 }, { 40, 8 } };
        for (int[] region : regions) {
            for (int y = 0; y < 8; y++) {
                for (int x = 0; x < 8; x++) {
                    int sx = x + region[0];
                    int sy = y + region[1];
                    if (sx >= src.getWidth() || sy >= src.getHeight()) {
                        continue; // drawImage fuera de bounds → clip, como canvas
                    }
                    int srcArgb = src.getRGB(sx, sy);
                    int dstArgb = head.getRGB(x, y);
                    head.setRGB(x, y, srcOver(srcArgb, dstArgb));
                }
            }
        }

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(head, "png", out);
        return "data:image/png;base64," + Base64.getEncoder().encodeToString(out.toByteArray());
    }

    /** Composición src-over (canvas drawImage): dst' = src*a + dst*(1-a). */
    public static int srcOver(int src, int dst) {
        int a = (src >>> 24) & 0xFF;
        if (a == 0) {
            return dst;
        }
        int da = (dst >>> 24) & 0xFF;
        int outA = a + da * (255 - a) / 255;
        if (outA == 0) {
            return 0;
        }
        int[] outChannel = new int[3];
        for (int i = 0; i < 3; i++) {
            int shift = 16 - i * 8;
            int sc = (src >> shift) & 0xFF;
            int dc = (dst >> shift) & 0xFF;
            outChannel[i] = (sc * a + dc * da * (255 - a) / 255) / outA;
        }
        return (outA << 24) | (outChannel[0] << 16) | (outChannel[1] << 8) | outChannel[2];
    }
}
