package com.yichen.mall.framework.storage;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 文件存储配置项：默认值、kebab-case 绑定与自定义覆盖。
 *
 * <p>用 {@link ApplicationContextRunner} 真正走一遍 Spring Boot 的属性绑定，
 * 能挡住「配置键写错但代码仍取默认值」这类静默失效。
 */
class StoragePropertiesTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(PropertiesConfig.class);

    @Test
    void defaultsAreLocalDiskAndFiveMegabytes() {
        runner.run(context -> {
            StorageProperties props = context.getBean(StorageProperties.class);

            assertEquals("local", props.getType());
            assertEquals("./uploads", props.getLocalDir());
            assertEquals("/uploads", props.getUrlPrefix());
            assertEquals(5L, props.getMaxSizeMb());
            assertEquals("http://127.0.0.1:9000", props.getEndpoint());
            assertEquals("", props.getPublicUrl());
            assertEquals("", props.getAccessKey());
            assertEquals("", props.getSecretKey());
            assertEquals("yichen-mall", props.getBucket());
        });
    }

    @Test
    void kebabCaseKeysBindToCamelCaseFields() {
        runner.withPropertyValues(
                        "yichen.mall.storage.type=minio",
                        "yichen.mall.storage.local-dir=/data/uploads",
                        "yichen.mall.storage.url-prefix=/static/img",
                        "yichen.mall.storage.max-size-mb=20",
                        "yichen.mall.storage.endpoint=http://minio:9000",
                        "yichen.mall.storage.public-url=https://cdn.example.com",
                        "yichen.mall.storage.access-key=ak",
                        "yichen.mall.storage.secret-key=sk",
                        "yichen.mall.storage.bucket=mall-prod")
                .run(context -> {
                    StorageProperties props = context.getBean(StorageProperties.class);

                    assertEquals("minio", props.getType());
                    assertEquals("/data/uploads", props.getLocalDir());
                    assertEquals("/static/img", props.getUrlPrefix());
                    assertEquals(20L, props.getMaxSizeMb());
                    assertEquals("http://minio:9000", props.getEndpoint());
                    assertEquals("https://cdn.example.com", props.getPublicUrl());
                    assertEquals("ak", props.getAccessKey());
                    assertEquals("sk", props.getSecretKey());
                    assertEquals("mall-prod", props.getBucket());
                });
    }

    @Test
    void settersRoundTripForProgrammaticUse() {
        StorageProperties props = new StorageProperties();
        props.setType("s3");
        props.setMaxSizeMb(1L);
        props.setBucket("b");

        assertEquals("s3", props.getType());
        assertEquals(1L, props.getMaxSizeMb());
        assertEquals("b", props.getBucket());
    }

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(StorageProperties.class)
    static class PropertiesConfig {
    }
}
