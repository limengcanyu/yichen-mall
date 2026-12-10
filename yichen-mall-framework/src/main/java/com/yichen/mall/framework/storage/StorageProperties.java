package com.yichen.mall.framework.storage;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 文件存储配置项。
 */
@ConfigurationProperties(prefix = "yichen.mall.storage")
public class StorageProperties {

    /** 存储类型：local（当前仅实现 local，预留 s3/oss） */
    private String type = "local";

    /** 本地磁盘根目录 */
    private String localDir = "./uploads";

    /** 对外访问 URL 前缀 */
    private String urlPrefix = "/uploads";

    /** 单文件大小上限（MB） */
    private long maxSizeMb = 5;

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
}
