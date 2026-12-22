package com.yichen.mall.framework.config;

import com.yichen.mall.framework.storage.FileStorage;
import com.yichen.mall.framework.storage.LocalDiskFileStorage;
import com.yichen.mall.framework.storage.MinioFileStorage;
import com.yichen.mall.framework.storage.StorageProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import java.nio.file.Path;
import java.nio.file.Paths;

/**
 * 文件存储装配：按 yichen.mall.storage.type 选择实现（local / minio）。
 * type=local 时额外注册静态资源映射，把 URL 前缀指向磁盘目录。
 */
@Configuration
@EnableConfigurationProperties(StorageProperties.class)
public class StorageConfig implements WebMvcConfigurer {

    private static final Logger log = LoggerFactory.getLogger(StorageConfig.class);

    private final StorageProperties properties;

    public StorageConfig(StorageProperties properties) {
        this.properties = properties;
    }

    @Bean
    public FileStorage fileStorage() {
        String type = isBlank(properties.getType()) ? "local" : properties.getType().trim().toLowerCase();
        switch (type) {
            case "local":
                log.info("文件存储：本地磁盘 {}", Paths.get(properties.getLocalDir()).toAbsolutePath().normalize());
                return new LocalDiskFileStorage(properties.getLocalDir(), properties.getUrlPrefix());
            case "minio":
            case "s3":
                if (isBlank(properties.getAccessKey()) || isBlank(properties.getSecretKey())) {
                    throw new IllegalStateException("启用对象存储需配置 yichen.mall.storage.access-key / secret-key");
                }
                log.info("文件存储：对象存储 {} 桶 {}", properties.getEndpoint(), properties.getBucket());
                return new MinioFileStorage(properties);
            default:
                throw new IllegalArgumentException("暂不支持的存储类型: " + properties.getType());
        }
    }

    @Override
    public void addResourceHandlers(ResourceHandlerRegistry registry) {
        // 对象存储的图片由其自身域名直出，无需后端映射静态资源
        if (isBlank(properties.getType()) || !"local".equalsIgnoreCase(properties.getType().trim())) {
            return;
        }
        Path root = Paths.get(properties.getLocalDir()).toAbsolutePath().normalize();
        String location = root.toUri().toString();
        registry.addResourceHandler(properties.getUrlPrefix() + "/**")
                .addResourceLocations(location);
    }

    private boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
