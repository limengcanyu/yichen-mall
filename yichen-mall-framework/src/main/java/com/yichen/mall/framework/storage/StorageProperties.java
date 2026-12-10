package com.yichen.mall.framework.storage;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 文件存储配置项。
 */
@ConfigurationProperties(prefix = "yichen.mall.storage")
public class StorageProperties {

    /** 存储类型：local（本地磁盘）/ minio（S3 兼容对象存储） */
    private String type = "local";

    /** 本地磁盘根目录（type=local 时生效） */
    private String localDir = "./uploads";

    /** 本地静态资源访问前缀（type=local 时生效） */
    private String urlPrefix = "/uploads";

    /** 单文件大小上限（MB） */
    private long maxSizeMb = 5;

    /** 对象存储服务地址，如 http://127.0.0.1:9000（type=minio 时生效） */
    private String endpoint = "http://127.0.0.1:9000";

    /** 对象存储对外访问基地址（浏览器可达），留空则复用 endpoint */
    private String publicUrl = "";

    /** 对象存储访问密钥 */
    private String accessKey = "";

    /** 对象存储访问密钥密码 */
    private String secretKey = "";

    /** 桶名，首次上传自动创建并设为公共读 */
    private String bucket = "yichen-mall";

    public String getType() {
        return type;
    }

    public void setType(String type) {
        this.type = type;
    }

    public String getLocalDir() {
        return localDir;
    }

    public void setLocalDir(String localDir) {
        this.localDir = localDir;
    }

    public String getUrlPrefix() {
        return urlPrefix;
    }

    public void setUrlPrefix(String urlPrefix) {
        this.urlPrefix = urlPrefix;
    }

    public long getMaxSizeMb() {
        return maxSizeMb;
    }

    public void setMaxSizeMb(long maxSizeMb) {
        this.maxSizeMb = maxSizeMb;
    }

    public String getEndpoint() {
        return endpoint;
    }

    public void setEndpoint(String endpoint) {
        this.endpoint = endpoint;
    }

    public String getPublicUrl() {
        return publicUrl;
    }

    public void setPublicUrl(String publicUrl) {
        this.publicUrl = publicUrl;
    }

    public String getAccessKey() {
        return accessKey;
    }

    public void setAccessKey(String accessKey) {
        this.accessKey = accessKey;
    }

    public String getSecretKey() {
        return secretKey;
    }

    public void setSecretKey(String secretKey) {
        this.secretKey = secretKey;
    }

    public String getBucket() {
        return bucket;
    }

    public void setBucket(String bucket) {
        this.bucket = bucket;
    }
}
