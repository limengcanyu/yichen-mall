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
 * 买家端图片上传（任意已登录角色可用：会员、游客令牌）。
 *
 * <p>与 {@link FileController}（仅管理端）分离，避免把 {@code /api/admin/**}
 * 的角色限制放开——买家只应能传评价图这类自己的内容。
 */
@RestController
@RequestMapping("/api/files")
public class UserFileController {

    /** 允许的图片类型 */
    private static final String[] IMAGE_EXT = {".png", ".jpg", ".jpeg", ".gif", ".webp"};

    private final FileStorage fileStorage;
    private final StorageProperties properties;

    public UserFileController(FileStorage fileStorage, StorageProperties properties) {
        this.fileStorage = fileStorage;
        this.properties = properties;
    }

    /**
     * 上传买家图片（评价图）。
     *
     * @param file   图片文件
     * @param subDir 业务子目录，默认 comment
     */
    @PostMapping("/upload")
    public R<FileUploadResult> upload(
            @RequestParam("file") MultipartFile file,
            @RequestParam(value = "subDir", defaultValue = "comment") String subDir) {
        long maxBytes = properties.getMaxSizeMb() * 1024 * 1024;
        String url = fileStorage.store(file, subDir, maxBytes, IMAGE_EXT);
        return R.ok(new FileUploadResult(url, file.getOriginalFilename(), file.getSize()));
    }
}
