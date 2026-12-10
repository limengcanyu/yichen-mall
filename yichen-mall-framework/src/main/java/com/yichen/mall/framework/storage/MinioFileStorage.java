package com.yichen.mall.framework.storage;

import com.yichen.mall.common.exception.BizException;
import io.minio.BucketExistsArgs;
import io.minio.MakeBucketArgs;
import io.minio.MinioClient;
import io.minio.PutObjectArgs;
import io.minio.SetBucketPolicyArgs;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.multipart.MultipartFile;

import java.io.InputStream;
import java.util.UUID;

/**
 * MinIO / S3 兼容对象存储实现。
 *
 * <p>首次上传时自动建桶并设置公共读策略，返回可直接访问的绝对 URL（由 public-url 决定域名，
 * 便于前端 CDN 或独立域名托管）。对象名同样使用 UUID，天然防覆盖与路径穿越。
 */
public class MinioFileStorage implements FileStorage {

    private static final Logger log = LoggerFactory.getLogger(MinioFileStorage.class);

    /** MinIO 客户端 */
    private final MinioClient client;
    /** 桶名 */
    private final String bucket;
    /** 浏览器可访问的对外基地址，如 http://127.0.0.1:9000 */
    private final String publicUrl;

    /** 桶与公共读策略是否已就绪（只需初始化一次） */
    private volatile boolean ready;

    public MinioFileStorage(StorageProperties properties) {
        this(buildClient(properties), properties.getBucket(), resolvePublicUrl(properties));
    }

    /**
     * 供测试注入自定义客户端（如本地 S3 兼容服务）。
     *
     * @param client    MinIO 客户端
     * @param bucket    桶名
     * @param publicUrl 对外访问基地址
     */
    public MinioFileStorage(MinioClient client, String bucket, String publicUrl) {
        this.client = client;
        this.bucket = bucket;
        this.publicUrl = trimTrailingSlash(publicUrl);
    }

    private static MinioClient buildClient(StorageProperties properties) {
        return MinioClient.builder()
                .endpoint(properties.getEndpoint())
                .credentials(properties.getAccessKey(), properties.getSecretKey())
                .build();
    }

    private static String resolvePublicUrl(StorageProperties properties) {
        String base = properties.getPublicUrl();
        return base == null || base.isBlank() ? properties.getEndpoint() : base;
    }

    @Override
    public String store(MultipartFile file, String subDir, long maxBytes, String[] allowedExt) {
        String ext = FileValidator.validate(file, maxBytes, allowedExt);
        String safeSub = FileValidator.sanitizeSubDir(subDir);
        String objectName = safeSub + "/" + UUID.randomUUID().toString().replace("-", "") + ext;
        ensureBucket();
        try (InputStream in = file.getInputStream()) {
            client.putObject(PutObjectArgs.builder()
                    .bucket(bucket)
                    .object(objectName)
                    .stream(in, file.getSize(), -1)
                    .contentType(contentType(ext))
                    .build());
            log.info("文件已上传至 MinIO: {}/{}", bucket, objectName);
        } catch (Exception e) {
            log.error("上传到 MinIO 失败: {}", objectName, e);
            throw new BizException("文件上传失败，请稍后重试");
        }
        return publicUrl + "/" + bucket + "/" + objectName;
    }

    /**
     * 惰性初始化：确认桶存在并设置公共读策略（图片需被前端直接引用）。
     */
    private void ensureBucket() {
        if (ready) {
            return;
        }
        synchronized (this) {
            if (ready) {
                return;
            }
            try {
                boolean exists = client.bucketExists(BucketExistsArgs.builder().bucket(bucket).build());
                if (!exists) {
                    client.makeBucket(MakeBucketArgs.builder().bucket(bucket).build());
                    log.info("已创建 MinIO 桶: {}", bucket);
                }
                client.setBucketPolicy(SetBucketPolicyArgs.builder()
                        .bucket(bucket)
                        .config(publicReadPolicy())
                        .build());
                ready = true;
            } catch (Exception e) {
                log.error("MinIO 初始化失败（桶 {}）", bucket, e);
                throw new BizException("对象存储初始化失败，请检查 MinIO 连接与凭据");
            }
        }
    }

    private String publicReadPolicy() {
        return "{\"Version\":\"2012-10-17\",\"Statement\":[{\"Effect\":\"Allow\","
                + "\"Principal\":{\"AWS\":[\"*\"]},"
                + "\"Action\":[\"s3:GetObject\"],"
                + "\"Resource\":[\"arn:aws:s3:::" + bucket + "/*\"]}]}";
    }

    private String contentType(String ext) {
        switch (ext) {
            case ".png":
                return "image/png";
            case ".jpg":
            case ".jpeg":
                return "image/jpeg";
            case ".gif":
                return "image/gif";
            case ".webp":
                return "image/webp";
            case ".svg":
                return "image/svg+xml";
            default:
                return "application/octet-stream";
        }
    }

    private String trimTrailingSlash(String url) {
        String s = url.trim();
        while (s.endsWith("/")) {
            s = s.substring(0, s.length() - 1);
        }
        return s;
    }
}
