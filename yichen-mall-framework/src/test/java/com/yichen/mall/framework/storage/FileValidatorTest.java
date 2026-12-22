package com.yichen.mall.framework.storage;

import com.yichen.mall.common.exception.BizException;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;

import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 上传校验：空文件、大小边界、扩展名白名单、魔数匹配与子目录清洗。
 *
 * <p>本地磁盘与对象存储共用本类，这里是两条上传链路唯一的规则来源。
 */
class FileValidatorTest {

    private static final String[] IMAGE_EXT = {".png", ".jpg", ".jpeg", ".gif", ".webp"};
    private static final long MAX_BYTES = 5 * 1024 * 1024;
    private static final byte[] PNG = {
            (byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A, 1, 2, 3, 4
    };
    private static final byte[] JPG = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 1, 2};
    private static final byte[] GIF = {'G', 'I', 'F', '8', '9', 'a', 1, 2};
    private static final byte[] WEBP = {'R', 'I', 'F', 'F', 0, 0, 0, 0, 'W', 'E', 'B', 'P'};

    @Test
    void nullFileRejected() {
        BizException e = assertThrows(BizException.class,
                () -> FileValidator.validate(null, MAX_BYTES, IMAGE_EXT));
        assertTrue(e.getMessage().contains("不能为空"));
    }

    @Test
    void emptyFileRejected() {
        MockMultipartFile file = new MockMultipartFile("file", "a.png", "image/png", new byte[0]);
        BizException e = assertThrows(BizException.class,
                () -> FileValidator.validate(file, MAX_BYTES, IMAGE_EXT));
        assertTrue(e.getMessage().contains("不能为空"));
    }

    @Test
    void sizeExactlyAtLimitPasses() {
        MockMultipartFile file = new MockMultipartFile("file", "a.png", "image/png", PNG);

        assertEquals(".png", FileValidator.validate(file, PNG.length, IMAGE_EXT));
    }

    @Test
    void sizeOneByteOverLimitRejected() {
        MockMultipartFile file = new MockMultipartFile("file", "a.png", "image/png", PNG);
        BizException e = assertThrows(BizException.class,
                () -> FileValidator.validate(file, PNG.length - 1, IMAGE_EXT));
        assertTrue(e.getMessage().contains("不能超过"));
    }

    @Test
    void extensionlessNameRejected() {
        MockMultipartFile file = new MockMultipartFile("file", "photo", "image/png", PNG);
        BizException e = assertThrows(BizException.class,
                () -> FileValidator.validate(file, MAX_BYTES, IMAGE_EXT));
        assertTrue(e.getMessage().contains("不支持的文件类型"));
    }

    @Test
    void trailingDotRejected() {
        MockMultipartFile file = new MockMultipartFile("file", "photo.", "image/png", PNG);
        assertThrows(BizException.class, () -> FileValidator.validate(file, MAX_BYTES, IMAGE_EXT));
    }

    @Test
    void nullOriginalFilenameRejected() {
        MockMultipartFile file = new MockMultipartFile("file", null, "image/png", PNG);
        assertThrows(BizException.class, () -> FileValidator.validate(file, MAX_BYTES, IMAGE_EXT));
    }

    @Test
    void uppercaseExtensionIsNormalizedToLowercase() {
        MockMultipartFile file = new MockMultipartFile("file", "PHOTO.PNG", "image/png", PNG);

        assertEquals(".png", FileValidator.validate(file, MAX_BYTES, IMAGE_EXT));
    }

    @Test
    void jpgAndGifAndWebpMagicAccepted() {
        assertEquals(".jpg", FileValidator.validate(
                new MockMultipartFile("file", "a.jpg", "image/jpeg", JPG), MAX_BYTES, IMAGE_EXT));
        assertEquals(".gif", FileValidator.validate(
                new MockMultipartFile("file", "a.gif", "image/gif", GIF), MAX_BYTES, IMAGE_EXT));
        assertEquals(".webp", FileValidator.validate(
                new MockMultipartFile("file", "a.webp", "image/webp", WEBP), MAX_BYTES, IMAGE_EXT));
    }

    @Test
    void truncatedWebpRejected() {
        byte[] shortWebp = {'R', 'I', 'F', 'F', 0, 0, 0, 0, 'W', 'E', 'B'};
        MockMultipartFile file = new MockMultipartFile("file", "a.webp", "image/webp", shortWebp);

        BizException e = assertThrows(BizException.class,
                () -> FileValidator.validate(file, MAX_BYTES, IMAGE_EXT));
        assertTrue(e.getMessage().contains("内容与扩展名不符"));
    }

    @Test
    void fileShorterThanThreeBytesRejected() {
        MockMultipartFile file = new MockMultipartFile("file", "a.png", "image/png",
                new byte[]{(byte) 0x89, 'P'});

        assertThrows(BizException.class, () -> FileValidator.validate(file, MAX_BYTES, IMAGE_EXT));
    }

    @Test
    void unknownExtensionPassesWhenWhitelisted() {
        MockMultipartFile file = new MockMultipartFile("file", "a.bin", "application/octet-stream",
                "abc".getBytes(StandardCharsets.UTF_8));

        assertEquals(".bin", FileValidator.validate(file, MAX_BYTES, new String[]{".bin"}));
    }

    @Test
    void sanitizeSubDirKeepsSafeCharacters() {
        assertEquals("goods", FileValidator.sanitizeSubDir("goods"));
        assertEquals("comment_2024-01", FileValidator.sanitizeSubDir("comment_2024-01"));
    }

    @Test
    void sanitizeSubDirRejectsTraversal() {
        assertEquals("etc", FileValidator.sanitizeSubDir("../../etc"));
    }

    @Test
    void sanitizeSubDirFallsBackToCommonWhenEmptyOrDirty() {
        assertEquals("common", FileValidator.sanitizeSubDir(null));
        assertEquals("common", FileValidator.sanitizeSubDir("   "));
        assertEquals("common", FileValidator.sanitizeSubDir("评价"));
    }
}
