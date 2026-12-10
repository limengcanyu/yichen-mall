package com.yichen.mall.framework.storage;

import com.yichen.mall.common.exception.BizException;
import io.minio.BucketExistsArgs;
import io.minio.MakeBucketArgs;
import io.minio.MinioClient;
import io.minio.PutObjectArgs;
import io.minio.SetBucketPolicyArgs;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.mock.web.MockMultipartFile;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * MinIO 对象存储实现单测：校验对象命名、类型、桶初始化与公共读策略，不依赖真实服务。
 */
class MinioFileStorageTest {

    private static final long MAX_BYTES = 5 * 1024 * 1024;
    private static final String[] IMAGE_EXT = {".png", ".jpg", ".jpeg", ".gif", ".webp", ".svg"};
    private static final byte[] PNG_BYTES = {
            (byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A, 1, 2, 3, 4
    };

    @Test
    @DisplayName("上传返回对象存储公网地址，并按子目录+UUID 命名")
    void storeReturnsObjectUrl() throws Exception {
        MinioClient client = mock(MinioClient.class);
        when(client.bucketExists(any(BucketExistsArgs.class))).thenReturn(false);
        MinioFileStorage storage = new MinioFileStorage(client, "yichen-mall", "http://127.0.0.1:9000/");

        String url = storage.store(image("photo.png", PNG_BYTES), "goods", MAX_BYTES, IMAGE_EXT);

        assertTrue(url.startsWith("http://127.0.0.1:9000/yichen-mall/goods/"), "URL 前缀异常: " + url);
        assertTrue(url.endsWith(".png"), "扩展名丢失: " + url);
        assertEquals(1, url.split("/goods/").length - 1, "子目录应出现一次");

        ArgumentCaptor<PutObjectArgs> captor = ArgumentCaptor.forClass(PutObjectArgs.class);
        verify(client).putObject(captor.capture());
        assertEquals("yichen-mall", captor.getValue().bucket());
        assertEquals("image/png", captor.getValue().contentType());
        assertTrue(captor.getValue().object().startsWith("goods/"), "对象名未带上子目录");
    }

    @Test
    @DisplayName("桶不存在时自动创建并设置公共读策略")
    void createsBucketAndPolicyWhenMissing() throws Exception {
        MinioClient client = mock(MinioClient.class);
        when(client.bucketExists(any(BucketExistsArgs.class))).thenReturn(false);
        MinioFileStorage storage = new MinioFileStorage(client, "yichen-mall", "http://127.0.0.1:9000");

        storage.store(image("a.png", PNG_BYTES), "goods", MAX_BYTES, IMAGE_EXT);

        verify(client).makeBucket(any(MakeBucketArgs.class));
        ArgumentCaptor<SetBucketPolicyArgs> captor = ArgumentCaptor.forClass(SetBucketPolicyArgs.class);
        verify(client).setBucketPolicy(captor.capture());
        assertTrue(captor.getValue().config().contains("s3:GetObject"), "策略未授权读对象");
        assertTrue(captor.getValue().config().contains("arn:aws:s3:::yichen-mall/*"), "策略资源范围错误");
    }

    @Test
    @DisplayName("桶已存在时不重复创建")
    void skipsCreateWhenBucketExists() throws Exception {
        MinioClient client = mock(MinioClient.class);
        when(client.bucketExists(any(BucketExistsArgs.class))).thenReturn(true);
        MinioFileStorage storage = new MinioFileStorage(client, "yichen-mall", "http://127.0.0.1:9000");

        storage.store(image("a.png", PNG_BYTES), "goods", MAX_BYTES, IMAGE_EXT);

        verify(client, never()).makeBucket(any(MakeBucketArgs.class));
    }

    @Test
    @DisplayName("非法扩展名在触达对象存储前被拦截")
    void rejectsIllegalExtension() throws Exception {
        MinioClient client = mock(MinioClient.class);
        MinioFileStorage storage = new MinioFileStorage(client, "yichen-mall", "http://127.0.0.1:9000");

        assertThrows(BizException.class,
                () -> storage.store(image("evil.exe", PNG_BYTES), "goods", MAX_BYTES, IMAGE_EXT));
        verify(client, never()).putObject(any(PutObjectArgs.class));
    }

    @Test
    @DisplayName("伪装扩展名（内容与后缀不符）被拦截")
    void rejectsFakeImage() {
        MinioClient client = mock(MinioClient.class);
        MinioFileStorage storage = new MinioFileStorage(client, "yichen-mall", "http://127.0.0.1:9000");

        assertThrows(BizException.class,
                () -> storage.store(image("fake.png", "not a png".getBytes()), "goods", MAX_BYTES, IMAGE_EXT));
    }

    @Test
    @DisplayName("子目录含路径穿越字符时被清洗")
    void sanitizesSubDir() throws Exception {
        MinioClient client = mock(MinioClient.class);
        when(client.bucketExists(any(BucketExistsArgs.class))).thenReturn(true);
        MinioFileStorage storage = new MinioFileStorage(client, "yichen-mall", "http://127.0.0.1:9000");

        String url = storage.store(image("a.png", PNG_BYTES), "../../etc", MAX_BYTES, IMAGE_EXT);

        assertTrue(url.contains("/yichen-mall/etc/"), "路径穿越未被清洗: " + url);
    }

    private MockMultipartFile image(String name, byte[] content) {
        return new MockMultipartFile("file", name, "application/octet-stream", content);
    }

    private MockMultipartFile image(String name, String content) {
        return image(name, content.getBytes());
    }
}
