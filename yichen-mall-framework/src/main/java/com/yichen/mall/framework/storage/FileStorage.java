package com.yichen.mall.framework.storage;

import org.springframework.web.multipart.MultipartFile;

/**
 * 文件存储抽象。当前提供本地磁盘实现，后续可加 S3/OSS 实现而不改动调用方。
 */
public interface FileStorage {

    /**
     * 保存文件并返回可公开访问的 URL 路径。
     *
     * @param file       上传文件
     * @param subDir     业务子目录（如 goods），用于分类存放
     * @param maxBytes   允许的最大字节数
     * @param allowedExt 允许的扩展名（小写，含点，如 .png）
     * @return 公开访问 URL（相对路径，如 /uploads/goods/xxx.png）
     */
    String store(MultipartFile file, String subDir, long maxBytes, String[] allowedExt);
}
