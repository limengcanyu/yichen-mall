package com.yichen.mall.framework.storage;

import com.yichen.mall.common.exception.BizException;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Locale;

/**
 * 上传文件校验工具：空文件、大小、扩展名白名单、文件头魔数、子目录清洗。
 *
 * <p>本地磁盘与对象存储实现共用同一套校验，避免两处规则漂移。
 */
public final class FileValidator {

    private static final int MAGIC_HEAD_BYTES = 12;

    private FileValidator() {
    }

    /**
     * 校验上传文件并返回规范化后的扩展名（小写，含点）。
     *
     * @param file       上传文件
     * @param maxBytes   允许的最大字节数
     * @param allowedExt 允许的扩展名（小写，含点）
     * @return 规范化扩展名
     */
    public static String validate(MultipartFile file, long maxBytes, String[] allowedExt) {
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
        return ext;
    }

    /**
     * 清洗业务子目录名，只保留字母数字下划线短横线，空值回落为 common。
     *
     * @param subDir 原始子目录
     * @return 安全子目录名
     */
    public static String sanitizeSubDir(String subDir) {
        if (subDir == null || subDir.isBlank()) {
            return "common";
        }
        String clean = subDir.replaceAll("[^a-zA-Z0-9_-]", "");
        return clean.isEmpty() ? "common" : clean;
    }

    private static String extension(String name) {
        int i = name.lastIndexOf('.');
        if (i < 0 || i == name.length() - 1) {
            return "";
        }
        return name.substring(i);
    }

    private static boolean matchesMagic(String ext, MultipartFile file) {
        try {
            byte[] head = new byte[MAGIC_HEAD_BYTES];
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
                    String text = new String(head, 0, n, StandardCharsets.UTF_8);
                    return text.contains("<svg") || text.contains("<?xml");
                default:
                    return true;
            }
        } catch (IOException e) {
            return false;
        }
    }
}
