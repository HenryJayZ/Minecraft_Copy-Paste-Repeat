package com.copypasterepeat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.security.MessageDigest;
import java.util.HashSet;
import java.util.Set;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;

class TextureIntegrityTest {
    private static final String[] TEXTURES = {
            "assets/copy_paste_repeat/textures/item/wand_copy.png",
            "assets/copy_paste_repeat/textures/item/wand_paste_block.png",
            "assets/copy_paste_repeat/textures/item/wand_paste_entity.png"
    };

    @Test
    void itemTexturesAreCrispNonEmpty16x16RgbaAndDistinct() throws Exception {
        Set<String> hashes = new HashSet<>();
        for (String path : TEXTURES) {
            byte[] bytes = readResource(path);
            hashes.add(sha256(bytes));
            BufferedImage image = ImageIO.read(new java.io.ByteArrayInputStream(bytes));
            assertNotNull(image, path);
            assertEquals(16, image.getWidth(), path + " width");
            assertEquals(16, image.getHeight(), path + " height");
            assertTrue(image.getColorModel().hasAlpha(), path + " must have alpha channel");
            int transparent = 0;
            int opaque = 0;
            boolean darkOutline = false;
            for (int y = 0; y < 16; y++) {
                for (int x = 0; x < 16; x++) {
                    int argb = image.getRGB(x, y);
                    int alpha = (argb >>> 24) & 0xFF;
                    if (alpha == 0) {
                        transparent++;
                    } else if (alpha == 255) {
                        opaque++;
                    }
                    if (argb == 0xFF151822) {
                        darkOutline = true;
                    }
                }
            }
            assertTrue(transparent > 0, path + " should have transparent background");
            assertTrue(opaque > 80, path + " should contain a substantial opaque icon");
            assertTrue(darkOutline, path + " should contain the #151822 dark outline color");
        }
        assertEquals(3, hashes.size(), "the three wand textures must have distinct SHA-256 hashes");
    }

    @Test
    void modIconIs64x64Rgba() throws Exception {
        byte[] bytes = readResource("assets/copy_paste_repeat/icon.png");
        BufferedImage icon = ImageIO.read(new java.io.ByteArrayInputStream(bytes));
        assertNotNull(icon);
        assertEquals(64, icon.getWidth());
        assertEquals(64, icon.getHeight());
        assertTrue(icon.getColorModel().hasAlpha());
        int opaque = 0;
        for (int y = 0; y < 64; y++) {
            for (int x = 0; x < 64; x++) {
                if (((icon.getRGB(x, y) >>> 24) & 0xFF) == 255) {
                    opaque++;
                }
            }
        }
        assertTrue(opaque > 2000, "icon should be filled with an opaque badge");
    }

    private static byte[] readResource(String path) throws Exception {
        ClassLoader loader = TextureIntegrityTest.class.getClassLoader();
        try (InputStream in = loader.getResourceAsStream(path)) {
            assertNotNull(in, "Missing resource " + path);
            return in.readAllBytes();
        }
    }

    private static String sha256(byte[] bytes) throws Exception {
        byte[] digest = MessageDigest.getInstance("SHA-256").digest(bytes);
        StringBuilder sb = new StringBuilder();
        for (byte b : digest) {
            sb.append(String.format("%02x", b));
        }
        return sb.toString();
    }
}
