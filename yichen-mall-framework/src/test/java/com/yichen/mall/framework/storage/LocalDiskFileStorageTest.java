package com.yichen.mall.framework.storage;

import com.yichen.mall.common.exception.BizException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.web.MockMultipartFile;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 本地磁盘文件存储测试：正常上传、扩展名白名单、魔数校验、大小限制。
 */
class LocalDiskFileStorageTest {

    private static final String[] PNG = {".png"};

    @TempDir
    Path tempDir;

    private LocalDiskFileStorage storage() {
        return new LocalDiskFileStorage(tempDir.toString(), "/uploads");
    }

    /** 1x1 透明 PNG 的真实字节 */
    private byte[] tinyPng() {
        return java.util.Base64.getDecoder().decode(
                "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8DwHwAFAAH/q842iQAAAABJRU5ErkJggg==");
    }

    @Test
    void storesValidPngAndReturnsUrl() throws Exception {
        MockMultipartFile file = new MockMultipartFile("file", "photo.png", "image/png", tinyPng());
        String url = storage().store(file, "goods", 5 * 1024 * 1024, PNG);
        assertTrue(url.startsWith("/uploads/goods/"));
        assertTrue(url.endsWith(".png"));
        String storedName = url.substring(url.lastIndexOf('/') + 1);
        assertTrue(Files.exists(tempDir.resolve("goods").resolve(storedName)));
    }

    @Test
    void rejectsDisallowedExtension() {
        MockMultipartFile file = new MockMultipartFile("file", "photo.exe", "application/octet-stream", tinyPng());
        BizException ex = assertThrows(BizException.class,
                () -> storage().store(file, "goods", 5 * 1024 * 1024, PNG));
        assertTrue(ex.getMessage().contains("不支持的文件类型"));
    }

    @Test
    void rejectsMismatchedMagicBytes() {
        MockMultipartFile file = new MockMultipartFile("file", "fake.png", "image/png", "not a png".getBytes());
        BizException ex = assertThrows(BizException.class,
                () -> storage().store(file, "goods", 5 * 1024 * 1024, PNG));
        assertTrue(ex.getMessage().contains("扩展名不符"));
    }

    @Test
    void rejectsOversizedFile() {
        MockMultipartFile file = new MockMultipartFile("file", "big.png", "image/png", new byte[1024]);
        BizException ex = assertThrows(BizException.class, () -> storage().store(file, "goods", 512, PNG));
        assertTrue(ex.getMessage().contains("不能超过"));
    }

    @Test
    void sanitizesSubDirectory() throws Exception {
        MockMultipartFile file = new MockMultipartFile("file", "photo.png", "image/png", tinyPng());
        String url = storage().store(file, "../../etc", 5 * 1024 * 1024, PNG);
        assertTrue(url.startsWith("/uploads/etc/"));
        assertEquals(1, Files.list(tempDir).count());
    }
}
