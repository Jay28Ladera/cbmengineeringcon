package com.asmsi.admin_system.service;

import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.ImageOutputStream;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;

/** Small JPEG previews of uploaded pictures, so lists of photos load fast. */
public final class Thumbs {
    private Thumbs() {}

    static final int SIZE = 480;

    /** A preview of a JPEG, PNG or GIF picture, or null when it can't be read. */
    public static byte[] of(byte[] bytes, String contentType) {
        if (bytes == null || contentType == null) return null;
        if (!contentType.equals("image/jpeg") && !contentType.equals("image/png") && !contentType.equals("image/gif")) return null;
        try {
            BufferedImage src = ImageIO.read(new ByteArrayInputStream(bytes));
            if (src == null) return null;
            int w = src.getWidth(), h = src.getHeight();
            double k = Math.min(1.0, (double) SIZE / Math.max(w, h));
            int tw = Math.max(1, (int) Math.round(w * k)), th = Math.max(1, (int) Math.round(h * k));
            BufferedImage out = new BufferedImage(tw, th, BufferedImage.TYPE_INT_RGB);
            Graphics2D g = out.createGraphics();
            g.setColor(Color.WHITE); g.fillRect(0, 0, tw, th);
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
            g.drawImage(src, 0, 0, tw, th, null);
            g.dispose();
            ImageWriter writer = ImageIO.getImageWritersByFormatName("jpeg").next();
            ByteArrayOutputStream buf = new ByteArrayOutputStream();
            try (ImageOutputStream ios = ImageIO.createImageOutputStream(buf)) {
                writer.setOutput(ios);
                ImageWriteParam p = writer.getDefaultWriteParam();
                p.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
                p.setCompressionQuality(0.78f);
                writer.write(null, new IIOImage(out, null, null), p);
            } finally { writer.dispose(); }
            return buf.toByteArray();
        } catch (Exception | OutOfMemoryError e) {
            return null;
        }
    }
}
