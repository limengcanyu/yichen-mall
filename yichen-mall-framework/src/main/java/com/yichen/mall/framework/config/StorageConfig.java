package com.yichen.mall.framework.config;

import com.yichen.mall.framework.storage.FileStorage;
import com.yichen.mall.framework.storage.LocalDiskFileStorage;
import com.yichen.mall.framework.storage.StorageProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import java.nio.file.Path;
import java.nio.file.Paths;

/**
 * 文件存储装配 + 静态资源映射：把 URL 前缀映射到磁盘目录，供前端/H5 直接访问上传图片。
 */
@Configuration
@EnableConfigurationProperties(StorageProperties.class)
public class StorageConfig implements WebMvcConfigurer {

    private final StorageProperties properties;

    public StorageConfig(StorageProperties properties) {
        this.properties = properties;
    }

    @Bean
    public FileStorage fileStorage() {
        if (!"local".equalsIgnoreCase(properties.getType())) {
            throw new IllegalArgumentException("暂不支持的存储类型: " + properties.getType());
        }
        return new LocalDiskFileStorage(properties.getLocalDir(), properties.getUrlPrefix());
    }

    @Override
    public void addResourceHandlers(ResourceHandlerRegistry registry) {
        Path root = Paths.get(properties.getLocalDir()).toAbsolutePath().normalize();
        String location = root.toUri().toString();
        registry.addResourceHandler(properties.getUrlPrefix() + "/**")
                .addResourceLocations(location);
    }
}
