package com.yichen.mall;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * 易宸商城 · 易用的电商底座。启动类：聚合各业务模块。
 */
@SpringBootApplication
@EnableScheduling
public class YichenApplication {

    public static void main(String[] args) {
        SpringApplication.run(YichenApplication.class, args);
    }
}
