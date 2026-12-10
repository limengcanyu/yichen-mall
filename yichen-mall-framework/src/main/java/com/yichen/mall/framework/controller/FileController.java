package com.yichen.mall.framework.controller;

import com.yichen.mall.common.api.R;
import com.yichen.mall.framework.dto.FileUploadResult;
import com.yichen.mall.framework.storage.FileStorage;
import com.yichen.mall.framework.storage.StorageProperties;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/**
 * 文件上传接口（仅 ADMIN，路径前缀由鉴权拦截器保证）。
 */
@RestController
@RequestMapping("/api/admin/files")
public class FileController {

    /** 允许的图片类型 */
    private static final String[] IMAGE_EXT = {".png", ".jpg", ".jpeg", ".gif", ".webp", ".svg"};

    private final FileStorage fileStorage;
    private final StorageProperties properties;

    public FileController(FileStorage fileStorage, StorageProperties properties) {
        this.fileStorage = fileStorage;
        this.properties = properties;
    }

    /**
     * 上传商品图片。
     *
     * @param file   图片文件
     * @param subDir 业务子目录，默认 goods
     * @return 上传结果（含可访问 URL）
     */
    @PostMapping("/upload")
    public R<FileUploadResult> upload(
            @RequestParam("file") MultipartFile file,
            @RequestParam(value = "subDir", defaultValue = "goods") String subDir) {
        long maxBytes = properties.getMaxSizeMb() * 1024 * 1024;
        String url = fileStorage.store(file, subDir, maxBytes, IMAGE_EXT);
        return R.ok(new FileUploadResult(url, file.getOriginalFilename(), file.getSize()));
    }
}
