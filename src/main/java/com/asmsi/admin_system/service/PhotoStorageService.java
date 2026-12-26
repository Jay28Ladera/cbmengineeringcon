package com.asmsi.admin_system.service;

import com.cloudinary.Cloudinary;
import com.cloudinary.utils.ObjectUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Stores staff photos. Uses Cloudinary when its keys are set, because hosts such as Render
 * wipe the local disk on every deploy. Falls back to the local uploads/ folder otherwise
 * (fine for development).
 */
@Service
public class PhotoStorageService {

    private static final Logger log = LoggerFactory.getLogger(PhotoStorageService.class);
    private static final Set<String> TYPES = Set.of("image/jpeg", "image/png", "image/webp");
    public static final long MAX_BYTES = 3 * 1024 * 1024;

    @Value("${cloudinary.cloud-name:}") private String cloudName;
    @Value("${cloudinary.api-key:}") private String apiKey;
    @Value("${cloudinary.api-secret:}") private String apiSecret;

    /** Thrown with a message that can be shown to the user. */
    public static class PhotoException extends Exception {
        public PhotoException(String message) { super(message); }
    }

    /** True when Cloudinary keys are set (photos go to the cloud, not the local uploads folder). */
    public boolean isCloudConfigured() { return !blank(cloudName) && !blank(apiKey) && !blank(apiSecret); }

    /** Saves the photo and returns its public URL. */
    public String store(MultipartFile file, String folder) throws PhotoException {
        if (file == null || file.isEmpty()) throw new PhotoException("No photo was selected.");
        if (file.getSize() > MAX_BYTES) throw new PhotoException("The photo is larger than 3 MB.");
        String type = file.getContentType() == null ? "" : file.getContentType().toLowerCase();
        if (!TYPES.contains(type)) throw new PhotoException("Use a JPG, PNG or WebP photo.");

        if (!blank(cloudName) && !blank(apiKey) && !blank(apiSecret)) {
            try {
                Cloudinary cloudinary = new Cloudinary(ObjectUtils.asMap(
                        "cloud_name", cloudName, "api_key", apiKey, "api_secret", apiSecret, "secure", true));
                Map<?, ?> result = cloudinary.uploader().upload(file.getBytes(), ObjectUtils.asMap(
                        "folder", "cbm/" + folder,
                        "resource_type", "image",
                        "transformation", "c_fill,g_face,w_400,h_400,q_auto,f_auto"));
                Object url = result.get("secure_url");
                if (url != null) return url.toString();
            } catch (Exception e) {
                log.warn("Cloudinary upload failed, saving locally instead: {}", e.getMessage());
            }
        }

        try {
            String ext = switch (type) { case "image/png" -> ".png"; case "image/webp" -> ".webp"; default -> ".jpg"; };
            Path dir = Paths.get("uploads", folder);
            Files.createDirectories(dir);
            String name = UUID.randomUUID() + ext;
            Files.copy(file.getInputStream(), dir.resolve(name), StandardCopyOption.REPLACE_EXISTING);
            return "/uploads/" + folder + "/" + name;
        } catch (IOException e) {
            log.error("Could not save photo: {}", e.getMessage());
            throw new PhotoException("The photo could not be saved. Please try again.");
        }
    }


    // ------------------------------------------------------------------ attached pictures (site photos, receipts…)

    /** A picture kept on Cloudinary: its address and its id there (for removing it). */
    public record Upload(String url, String publicId) {}

    private Cloudinary cloud() {
        return new Cloudinary(ObjectUtils.asMap("cloud_name", cloudName, "api_key", apiKey, "api_secret", apiSecret, "secure", true));
    }

    /**
     * Uploads a picture as it is (no cropping: receipts must stay readable). Returns null when
     * Cloudinary is not set up or the upload failed, so the caller can keep the picture itself.
     */
    public Upload upload(byte[] bytes, String folder) {
        if (!isCloudConfigured() || bytes == null || bytes.length == 0) return null;
        try {
            Map<?, ?> r = cloud().uploader().upload(bytes, ObjectUtils.asMap("folder", "cbm/" + folder, "resource_type", "image"));
            Object url = r.get("secure_url"), id = r.get("public_id");
            return url == null || id == null ? null : new Upload(url.toString(), id.toString());
        } catch (Exception e) {
            log.warn("Cloudinary upload failed, keeping the picture in the database: {}", e.getMessage());
            return null;
        }
    }

    /** Removes a picture from Cloudinary. Failures are only logged: the record is already gone. */
    public void delete(String publicId) {
        if (!isCloudConfigured() || blank(publicId)) return;
        try { cloud().uploader().destroy(publicId, ObjectUtils.asMap("resource_type", "image", "invalidate", true)); }
        catch (Exception e) { log.warn("Could not remove {} from Cloudinary: {}", publicId, e.getMessage()); }
    }

    /** A small preview of a Cloudinary picture (at most 480 px), made by Cloudinary when first asked for. */
    public static String previewOf(String url) {
        if (url == null) return null;
        int i = url.indexOf("/image/upload/");
        return i < 0 ? url : url.substring(0, i + 14) + "c_limit,w_480,h_480,q_auto,f_auto/" + url.substring(i + 14);
    }

    private static boolean blank(String s) { return s == null || s.isBlank(); }
}
