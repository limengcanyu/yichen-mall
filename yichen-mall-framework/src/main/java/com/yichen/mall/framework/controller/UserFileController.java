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
 * 买家端图片上传（任意已登录角色可用：会员、游客令牌）。
 *
 * <p>与 {@link FileController}（仅管理端）分离，避免把 {@code /api/admin/**}
 * 的角色限制放开——买家只应能传评价图这类自己的内容。
 */
@Tag(name = "文件上传（买家端）", description = "任意已登录角色（会员、游客令牌）上传自己的图片，仅评价图")
@RestController
@RequestMapping("/api/files")
public class UserFileController {

    /** 允许的图片类型 */
    private static final String[] IMAGE_EXT = {".png", ".jpg", ".jpeg", ".gif", ".webp"};

    /** 买家只能传评价图，子目录固定白名单，避免塞进商品/系统目录 */
    private static final Set<String> ALLOWED_SUB_DIRS = Set.of("comment");

    private final FileStorage fileStorage;
    private final StorageProperties properties;
    private final UploadThrottle uploadThrottle;

    public UserFileController(FileStorage fileStorage, StorageProperties properties,
                              UploadThrottle uploadThrottle) {
        this.fileStorage = fileStorage;
        this.properties = properties;
        this.uploadThrottle = uploadThrottle;
    }

    /**
     * 上传买家图片（评价图）。
     *
     * @param file   图片文件
     * @param subDir 业务子目录，默认 comment
     */
    @Operation(summary = "上传买家图片",
            description = "会员与游客令牌均可。subDir 固定白名单 comment，扩展名仅 png/jpg/jpeg/gif/webp，"
                    + "单文件上限取 yichen.mall.storage.max-size-mb；按用户节流；与 /api/admin/files 分离，不放开管理端目录")
    @PostMapping("/upload")
    public R<FileUploadResult> upload(
            @RequestParam(value = "file", required = false) MultipartFile file,
            @RequestParam(value = "subDir", defaultValue = "comment") String subDir) {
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
