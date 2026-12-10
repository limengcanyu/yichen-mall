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
        String ext = FileValidator.validate(file, maxBytes, allowedExt);
        String safeSub = FileValidator.sanitizeSubDir(subDir);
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
}
