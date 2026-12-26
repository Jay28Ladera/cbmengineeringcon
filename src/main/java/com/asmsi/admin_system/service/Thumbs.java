package com.asmsi.admin_system.service;

import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.ImageReadParam;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import javax.imageio.stream.ImageOutputStream;
import java.util.Iterator;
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
            BufferedImage src = read(bytes);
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

    /**
     * Decodes the picture at no more than about twice the preview size. A phone photo decoded whole takes 36-48 MB,
     * too much for the small server when several are uploaded; skipping pixels while reading keeps it to about 3 MB.
     */
    private static BufferedImage read(byte[] bytes) throws java.io.IOException {
        try (ImageInputStream in = ImageIO.createImageInputStream(new ByteArrayInputStream(bytes))) {
            if (in == null) return null;
            Iterator<ImageReader> readers = ImageIO.getImageReaders(in);
            if (!readers.hasNext()) return null;
            ImageReader r = readers.next();
            try {
                r.setInput(in, true, true);
                int longest = Math.max(r.getWidth(0), r.getHeight(0));
                ImageReadParam p = r.getDefaultReadParam();
                int step = Math.max(1, longest / (SIZE * 2));
                if (step > 1) p.setSourceSubsampling(step, step, 0, 0);
                return r.read(0, p);
            } finally { r.dispose(); }
        }
    }
}
