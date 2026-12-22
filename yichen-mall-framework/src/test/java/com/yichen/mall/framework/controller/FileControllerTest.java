package com.yichen.mall.framework.controller;

import com.yichen.mall.common.api.ResultCode;
import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.framework.security.LoginContext;
import com.yichen.mall.framework.storage.FileStorage;
import com.yichen.mall.framework.storage.StorageProperties;
import com.yichen.mall.framework.storage.UploadThrottle;
import com.yichen.mall.framework.web.advice.GlobalExceptionHandler;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 管理端上传接口：目录白名单、节流、上限换算与响应结构。
 *
 * <p>用 standalone MockMvc：不启动 Spring 上下文，但需要挂上 {@link GlobalExceptionHandler}
 * 才能断言业务码映射，否则测到的是 MockMvc 默认异常行为。
 */
class FileControllerTest {

    private static final byte[] PNG = {
            (byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A, 1, 2, 3, 4
    };
    private static final long MAX_BYTES = 5 * 1024 * 1024;

    private final FileStorage fileStorage = mock(FileStorage.class);
    private final UploadThrottle uploadThrottle = mock(UploadThrottle.class);
    private final StorageProperties properties = new StorageProperties();

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders
                .standaloneSetup(new FileController(fileStorage, properties, uploadThrottle))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
        LoginContext.set(new LoginContext.LoginUser(7L, "admin", "ADMIN"));
    }

    @AfterEach
    void tearDown() {
        LoginContext.clear();
    }

    @Test
    void uploadsIntoTemporaryGoodsDirByDefault() throws Exception {
        when(fileStorage.store(any(), eq("goods"), anyLong(), any())).thenReturn("/uploads/goods/a.png");

        mvc.perform(multipart("/api/admin/files/upload").file(image("main.png")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.url").value("/uploads/goods/a.png"))
                .andExpect(jsonPath("$.data.originalName").value("main.png"))
                .andExpect(jsonPath("$.data.size").value(PNG.length));

        verify(uploadThrottle).acquire(7L);
        verify(fileStorage).store(any(), eq("goods"), eq(MAX_BYTES), any());
    }

    @Test
    void acceptsWhitelistedBannerDir() throws Exception {
        when(fileStorage.store(any(), eq("banner"), anyLong(), any())).thenReturn("/uploads/banner/b.png");

        mvc.perform(multipart("/api/admin/files/upload")
                        .file(image("banner.png"))
                        .param("subDir", "banner"))
                .andExpect(jsonPath("$.code").value(0));

        verify(fileStorage).store(any(), eq("banner"), anyLong(), any());
    }

    @Test
    void rejectsSubDirOutsideAdminWhitelist() throws Exception {
        mvc.perform(multipart("/api/admin/files/upload")
                        .file(image("avatar.png"))
                        .param("subDir", "avatar"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(ResultCode.BIZ_ERROR.getCode()))
                .andExpect(jsonPath("$.msg").isNotEmpty());

        verify(fileStorage, never()).store(any(), any(), anyLong(), any());
    }

    @Test
    void throttleRejectionPropagatesBusinessCode() throws Exception {
        doThrow(new BizException(ResultCode.TOO_MANY_REQUESTS.getCode(), "上传过于频繁"))
                .when(uploadThrottle).acquire(7L);

        mvc.perform(multipart("/api/admin/files/upload").file(image("a.png")))
                .andExpect(jsonPath("$.code").value(ResultCode.TOO_MANY_REQUESTS.getCode()))
                .andExpect(jsonPath("$.msg").isNotEmpty());

        verify(fileStorage, never()).store(any(), any(), anyLong(), any());
    }

    @Test
    void maxBytesFollowsConfiguredMegabytes() throws Exception {
        properties.setMaxSizeMb(2);
        when(fileStorage.store(any(), any(), anyLong(), any())).thenReturn("/uploads/goods/a.png");

        mvc.perform(multipart("/api/admin/files/upload").file(image("a.png")))
                .andExpect(jsonPath("$.code").value(0));

        verify(fileStorage).store(any(), any(), eq(2 * 1024 * 1024L), any());
    }

    @Test
    void missingFilePartIsParameterError() throws Exception {
        mvc.perform(multipart("/api/admin/files/upload").param("subDir", "goods"))
                .andExpect(jsonPath("$.code").value(400));

        verify(fileStorage, never()).store(any(), any(), anyLong(), any());
    }

    @Test
    void anonymousCallsThrottleWithNullUser() throws Exception {
        LoginContext.clear();
        when(fileStorage.store(any(), any(), anyLong(), any())).thenReturn("/uploads/goods/a.png");

        mvc.perform(multipart("/api/admin/files/upload").file(image("a.png")))
                .andExpect(jsonPath("$.code").value(0));

        verify(uploadThrottle).acquire(isNull());
    }

    private MockMultipartFile image(String name) {
        return new MockMultipartFile("file", name, "image/png", PNG);
    }
}
