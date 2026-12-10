package com.yichen.mall.framework.storage;

import com.yichen.mall.common.exception.BizException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.Arrays;
import java.util.Locale;
import java.util.UUID;

/**
 * 本地磁盘文件存储：按业务子目录存放，UUID 重命名防覆盖与路径穿越。
 */
public class LocalDiskFileStorage implements FileStorage {

    private static final Logger log = LoggerFactory.getLogger(LocalDiskFileStorage.class);

    /** 对外 URL 前缀，与静态资源映射保持一致 */
    private final String urlPrefix;
    /** 磁盘根目录 */
    private final Path rootDir;

    public LocalDiskFileStorage(String rootDir, String urlPrefix) {
        this.rootDir = Paths.get(rootDir).toAbsolutePath().normalize();
        this.urlPrefix = urlPrefix;
    }

    @Override
    public String store(MultipartFile file, String subDir, long maxBytes, String[] allowedExt) {
        if (file == null || file.isEmpty()) {
            throw new BizException("上传文件不能为空");
        }
        if (file.getSize() > maxBytes) {
            throw new BizException("文件大小不能超过 " + (maxBytes / 1024 / 1024) + " MB");
        }
        String original = file.getOriginalFilename() == null ? "" : file.getOriginalFilename();
        String ext = extension(original).toLowerCase(Locale.ROOT);
        if (ext.isEmpty() || !Arrays.asList(allowedExt).contains(ext)) {
            throw new BizException("不支持的文件类型，仅允许 " + String.join("、", allowedExt));
        }
        // 校验文件头魔数，防止改扩展名上传伪装文件
        if (!matchesMagic(ext, file)) {
            throw new BizException("文件内容与扩展名不符");
        }
        String safeSub = sanitizeSubDir(subDir);
        String filename = UUID.randomUUID().toString().replace("-", "") + ext;
        Path dir = rootDir.resolve(safeSub);
        try {
            Files.createDirectories(dir);
            Path target = dir.resolve(filename).normalize();
            if (!target.startsWith(rootDir)) {
                throw new BizException("非法存储路径");
            }
            Files.copy(file.getInputStream(), target, StandardCopyOption.REPLACE_EXISTING);
            log.info("文件已保存: {}", target);
        } catch (IOException e) {
            throw new BizException("文件保存失败，请稍后重试");
        }
        return urlPrefix + "/" + safeSub + "/" + filename;
    }

    private String extension(String name) {
        int i = name.lastIndexOf('.');
        if (i < 0 || i == name.length() - 1) {
            return "";
        }
        return name.substring(i);
    }

    private String sanitizeSubDir(String subDir) {
        if (subDir == null || subDir.isBlank()) {
            return "common";
        }
        String clean = subDir.replaceAll("[^a-zA-Z0-9_-]", "");
        return clean.isEmpty() ? "common" : clean;
    }

    private boolean matchesMagic(String ext, MultipartFile file) {
        try {
            byte[] head = new byte[12];
            int n = file.getInputStream().read(head);
            if (n < 3) {
                return false;
            }
            switch (ext) {
                case ".png":
                    return head[0] == (byte) 0x89 && head[1] == 'P' && head[2] == 'N' && head[3] == 'G';
                case ".jpg":
                case ".jpeg":
                    return head[0] == (byte) 0xFF && head[1] == (byte) 0xD8 && head[2] == (byte) 0xFF;
                case ".gif":
                    return head[0] == 'G' && head[1] == 'I' && head[2] == 'F';
                case ".webp":
                    return n >= 12 && head[0] == 'R' && head[1] == 'I' && head[2] == 'F' && head[3] == 'F'
                            && head[8] == 'W' && head[9] == 'E' && head[10] == 'B' && head[11] == 'P';
                case ".svg":
                    // SVG 为文本，宽松校验：开头允许 BOM/空白后跟 <svg 或 <?xml
                    String text = new String(head, 0, n, java.nio.charset.StandardCharsets.UTF_8);
                    return text.contains("<svg") || text.contains("<?xml");
                default:
                    return true;
            }
        } catch (IOException e) {
            return false;
        }
    }
}
