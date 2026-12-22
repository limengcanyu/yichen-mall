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
 * 买家端上传接口：与管理端分离，只允许评价图目录，接受游客令牌身份。
 */
class UserFileControllerTest {

    private static final byte[] PNG = {
            (byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A, 1, 2, 3, 4
    };

    private final FileStorage fileStorage = mock(FileStorage.class);
    private final UploadThrottle uploadThrottle = mock(UploadThrottle.class);
    private final StorageProperties properties = new StorageProperties();

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders
                .standaloneSetup(new UserFileController(fileStorage, properties, uploadThrottle))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
        LoginContext.set(new LoginContext.LoginUser(-1001L, "guest", "GUEST"));
    }

    @AfterEach
    void tearDown() {
        LoginContext.clear();
    }

    @Test
    void uploadsIntoCommentDirByDefault() throws Exception {
        when(fileStorage.store(any(), eq("comment"), anyLong(), any())).thenReturn("/uploads/comment/c.png");

        mvc.perform(multipart("/api/files/upload").file(image("review.png")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.url").value("/uploads/comment/c.png"))
                .andExpect(jsonPath("$.data.originalName").value("review.png"));

        verify(fileStorage).store(any(), eq("comment"), anyLong(), any());
    }

    @Test
    void guestTokenIsThrottledUnderItsOwnId() throws Exception {
        when(fileStorage.store(any(), any(), anyLong(), any())).thenReturn("/uploads/comment/c.png");

        mvc.perform(multipart("/api/files/upload").file(image("a.png")))
                .andExpect(jsonPath("$.code").value(0));

        verify(uploadThrottle).acquire(-1001L);
    }

    @Test
    void rejectsGoodsDirEvenForLoggedInBuyer() throws Exception {
        mvc.perform(multipart("/api/files/upload")
                        .file(image("a.png"))
                        .param("subDir", "goods"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(ResultCode.BIZ_ERROR.getCode()));

        verify(fileStorage, never()).store(any(), any(), anyLong(), any());
    }

    @Test
    void throttleRejectionStopsBeforeStorage() throws Exception {
        doThrow(new BizException(ResultCode.TOO_MANY_REQUESTS.getCode(), "上传过于频繁"))
                .when(uploadThrottle).acquire(-1001L);

        mvc.perform(multipart("/api/files/upload").file(image("a.png")))
                .andExpect(jsonPath("$.code").value(ResultCode.TOO_MANY_REQUESTS.getCode()));

        verify(fileStorage, never()).store(any(), any(), anyLong(), any());
    }

    @Test
    void anonymousUploadStillPassesNullUserIdToThrottle() throws Exception {
        LoginContext.clear();
        when(fileStorage.store(any(), any(), anyLong(), any())).thenReturn("/uploads/comment/c.png");

        mvc.perform(multipart("/api/files/upload").file(image("a.png")))
                .andExpect(jsonPath("$.code").value(0));

        verify(uploadThrottle).acquire(isNull());
    }

    private MockMultipartFile image(String name) {
        return new MockMultipartFile("file", name, "image/png", PNG);
    }
}
