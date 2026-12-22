package com.yichen.mall.framework.config;

import com.yichen.mall.framework.storage.FileStorage;
import com.yichen.mall.framework.storage.LocalDiskFileStorage;
import com.yichen.mall.framework.storage.MinioFileStorage;
import com.yichen.mall.framework.storage.StorageProperties;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistration;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;

import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 存储装配：按配置选择实现、缺密钥拒绝、非法类型拒绝、静态资源映射只在本地磁盘注册。
 */
class StorageConfigTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(StorageConfig.class);

    @Test
    void localTypeWiresLocalDiskStorage() {
        runner.withPropertyValues("yichen.mall.storage.type=local")
                .run(context -> assertInstanceOf(LocalDiskFileStorage.class,
                        context.getBean(FileStorage.class)));
    }

    @Test
    void typeIsTrimmedAndCaseInsensitive() {
        runner.withPropertyValues("yichen.mall.storage.type= LOCAL ")
                .run(context -> assertInstanceOf(LocalDiskFileStorage.class,
                        context.getBean(FileStorage.class)));
    }

    @Test
    void blankTypeFallsBackToLocal() {
        runner.withPropertyValues("yichen.mall.storage.type=")
                .run(context -> assertInstanceOf(LocalDiskFileStorage.class,
                        context.getBean(FileStorage.class)));
    }

    @Test
    void minioTypeWiresObjectStorage() {
        runner.withPropertyValues(
                        "yichen.mall.storage.type=minio",
                        "yichen.mall.storage.access-key=ak",
                        "yichen.mall.storage.secret-key=sk")
                .run(context -> assertInstanceOf(MinioFileStorage.class,
                        context.getBean(FileStorage.class)));
    }

    @Test
    void s3IsAnAliasOfMinio() {
        runner.withPropertyValues(
                        "yichen.mall.storage.type=s3",
                        "yichen.mall.storage.access-key=ak",
                        "yichen.mall.storage.secret-key=sk")
                .run(context -> assertInstanceOf(MinioFileStorage.class,
                        context.getBean(FileStorage.class)));
    }

    @Test
    void minioWithoutCredentialsFailsFast() {
        runner.withPropertyValues("yichen.mall.storage.type=minio")
                .run(context -> {
                    assertNotNull(context.getStartupFailure(), "缺密钥应启动失败");
                    String message = deepestMessage(context.getStartupFailure());
                    assertTrue(message.contains("access-key"), "失败原因应指明缺哪个配置: " + message);
                });
    }

    @Test
    void unknownTypeIsRejected() {
        runner.withPropertyValues("yichen.mall.storage.type=oss")
                .run(context -> {
                    assertNotNull(context.getStartupFailure());
                    String message = deepestMessage(context.getStartupFailure());
                    assertTrue(message.contains("暂不支持的存储类型"), "失败原因应说明类型不支持: " + message);
                });
    }

    @Test
    void localTypeRegistersStaticResourceMapping() {
        StorageConfig config = new StorageConfig(propertiesOf("local", "/uploads"));
        ResourceHandlerRegistry registry = mockRegistry();

        config.addResourceHandlers(registry);

        verify(registry).addResourceHandler("/uploads/**");
    }

    @Test
    void customUrlPrefixIsUsedForMapping() {
        StorageConfig config = new StorageConfig(propertiesOf("local", "/static/img"));
        ResourceHandlerRegistry registry = mockRegistry();

        config.addResourceHandlers(registry);

        verify(registry).addResourceHandler("/static/img/**");
    }

    @Test
    void objectStorageSkipsStaticResourceMapping() {
        StorageConfig config = new StorageConfig(propertiesOf("minio", "/uploads"));
        ResourceHandlerRegistry registry = mockRegistry();

        config.addResourceHandlers(registry);

        verifyNoInteractions(registry);
    }

    private static StorageProperties propertiesOf(String type, String urlPrefix) {
        StorageProperties props = new StorageProperties();
        props.setType(type);
        props.setUrlPrefix(urlPrefix);
        return props;
    }

    private static ResourceHandlerRegistry mockRegistry() {
        ResourceHandlerRegistry registry = mock(ResourceHandlerRegistry.class);
        ResourceHandlerRegistration registration = mock(ResourceHandlerRegistration.class);
        when(registry.addResourceHandler(anyString())).thenReturn(registration);
        when(registration.addResourceLocations(anyString())).thenReturn(registration);
        return registry;
    }

    private static String deepestMessage(Throwable failure) {
        Throwable current = failure;
        while (current.getCause() != null) {
            current = current.getCause();
        }
        return String.valueOf(current.getMessage());
    }
}
