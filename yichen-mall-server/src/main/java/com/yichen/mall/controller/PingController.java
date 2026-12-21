package com.yichen.mall.controller;

import com.yichen.mall.common.api.R;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 健康探活示例接口，M1 引入真实业务后可移除。
 */
@RestController
@RequestMapping("/api")
public class PingController {

    @GetMapping("/ping")
    public R<String> ping() {
        return R.ok("pong @ yichen-mall v0.18.0");
    }
}
