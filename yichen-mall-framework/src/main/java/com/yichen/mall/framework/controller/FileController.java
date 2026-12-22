package com.yichen.mall.framework.controller;

import com.yichen.mall.common.api.R;
import com.yichen.mall.common.api.ResultCode;
import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.framework.dto.FileUploadResult;
import com.yichen.mall.framework.security.LoginContext;
import com.yichen.mall.framework.storage.FileStorage;
import com.yichen.mall.framework.storage.StorageProperties;
import com.yichen.mall.framework.storage.UploadThrottle;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.util.Set;

/**
 * 文件上传接口（仅 ADMIN，路径前缀由鉴权拦截器保证）。
 */
@Tag(name = "文件上传（管理端）", description = "管理端图片上传，仅 ADMIN")
@RestController
@RequestMapping("/api/admin/files")
public class FileController {

    /** 允许的图片类型 */
    private static final String[] IMAGE_EXT = {".png", ".jpg", ".jpeg", ".gif", ".webp"};

    /** 管理端只允许商品图、分类图与首页运营位图目录 */
    private static final Set<String> ALLOWED_SUB_DIRS = Set.of("goods", "category", "banner");

    private final FileStorage fileStorage;
    private final StorageProperties properties;
    private final UploadThrottle uploadThrottle;

    public FileController(FileStorage fileStorage, StorageProperties properties,
                          UploadThrottle uploadThrottle) {
        this.fileStorage = fileStorage;
        this.properties = properties;
        this.uploadThrottle = uploadThrottle;
    }

    /**
     * 上传商品图片。
     *
     * @param file   图片文件
     * @param subDir 业务子目录，默认 goods
     * @return 上传结果（含可访问 URL）
     */
    @Operation(summary = "上传管理端图片",
            description = "仅 ADMIN。subDir 白名单 goods/category/banner，扩展名仅 png/jpg/jpeg/gif/webp，"
                    + "单文件上限取 yichen.mall.storage.max-size-mb；按用户节流，超限抛业务错误；返回可访问 URL")
    @PostMapping("/upload")
    public R<FileUploadResult> upload(
            @RequestParam(value = "file", required = false) MultipartFile file,
            @RequestParam(value = "subDir", defaultValue = "goods") String subDir) {
        if (file == null || file.isEmpty()) {
            throw new BizException(ResultCode.PARAM_ERROR.getCode(), "请选择要上传的图片");
        }
        if (!ALLOWED_SUB_DIRS.contains(subDir)) {
            throw new BizException("不支持的上传目录：" + subDir);
        }
        uploadThrottle.acquire(LoginContext.getUserId());
        long maxBytes = properties.getMaxSizeMb() * 1024 * 1024;
        String url = fileStorage.store(file, subDir, maxBytes, IMAGE_EXT);
        return R.ok(new FileUploadResult(url, file.getOriginalFilename(), file.getSize()));
    }
}
